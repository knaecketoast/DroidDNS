// SPDX-License-Identifier: GPL-3.0-only
// Tests for the overlaid dnsproxy package. All sockets use ephemeral
// loopback ports. No privileged bind, helper, real DNS or external network.
package proxy

import (
	"bufio"
	"context"
	"errors"
	"io"
	"log/slog"
	"net"
	"net/http"
	"net/http/httptest"
	"net/netip"
	"os"
	"strings"
	"sync"
	"testing"
	"time"

	proxynetutil "github.com/AdguardTeam/dnsproxy/internal/netutil"
	"github.com/AdguardTeam/dnsproxy/upstream"
	"github.com/miekg/dns"
	"golang.org/x/sys/unix"
)

func dgCheck(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatal(err)
	}
}

func TestSessionProtocol(t *testing.T) {
	for _, tt := range []struct {
		enabled             bool
		input, output, rest string
	}{
		{false, "PR", "", "R"},
		{true, "", "", ""},
		{true, "P", "DROIDDNS_PAUSED\n", ""},
		{true, "XPR", "", "PR"},
		{true, "P\nR", "DROIDDNS_PAUSED\n", "R"},
		{true, "PPRR", "DROIDDNS_PAUSED\nDROIDDNS_PAUSED\nDROIDDNS_RESUMED\nDROIDDNS_RESUMED\n", ""},
	} {
		session := dgNewSession(tt.enabled)
		in := strings.NewReader(tt.input)
		var out strings.Builder
		session.monitor(in, &out)
		left, err := io.ReadAll(in)
		dgCheck(t, err)
		if out.String() != tt.output || string(left) != tt.rest ||
			(session != nil && (session.epoch != nil || session.change(true))) {
			t.Fatalf("unsafe control sequence %q", tt.input)
		}
	}
}

func TestSessionBacklog(t *testing.T) {
	// No accept/read loop at all. Exercise the last-resort kernel drain.
	s := dgNewSession(true)
	defer s.stop()
	udp, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	dgCheck(t, err)
	defer udp.Close()
	s.register(udp)
	tcp := dgPinnedListener(t)
	defer tcp.Close()
	s.listener(tcp)
	if !s.change(false) {
		t.Fatal("pause failed")
	}
	c, err := net.DialTimeout("tcp4", tcp.Addr().String(), time.Second)
	dgCheck(t, err)
	defer c.Close()
	u, err := net.Dial("udp4", udp.LocalAddr().String())
	dgCheck(t, err)
	defer u.Close()
	_, err = u.Write([]byte("queued"))
	dgCheck(t, err)
	if !s.change(true) {
		t.Fatal("resume failed")
	}
	dgCheck(t, c.SetReadDeadline(time.Now().Add(time.Second)))
	if n, e := c.Read(make([]byte, 1)); n != 0 || e == nil || errors.Is(e, os.ErrDeadlineExceeded) {
		t.Fatal("queued TCP survived")
	}
	_, err = u.Write([]byte("new"))
	dgCheck(t, err)
	dgCheck(t, udp.SetReadDeadline(time.Now().Add(time.Second)))
	var data [32]byte
	n, _, err := udp.ReadFrom(data[:])
	dgCheck(t, err)
	if string(data[:n]) != "new" {
		t.Fatal("queued UDP survived")
	}
}

// As on Android, bind to an explicit port. On Linux a bind to port zero
// does not reserve the assigned port across a listener shutdown.
func dgPinnedListener(t *testing.T) *net.TCPListener {
	t.Helper()
	tmp, err := net.ListenTCP("tcp4", &net.TCPAddr{IP: net.IPv4(127, 0, 0, 1)})
	dgCheck(t, err)
	addr := tmp.Addr().(*net.TCPAddr)
	dgCheck(t, tmp.Close())
	tcp, err := dgListenTCP(addr.String())
	dgCheck(t, err)
	return tcp
}

// WSL's kernel may lack CONFIG_INET_DIAG_DESTROY. Model tcp_abort/tcp_done
// on our own socket. The first shutdown disconnects a LISTEN socket. The
// second sets both shutdown bits on TCP_CLOSE despite returning ENOTCONN.
// Omitting it masks the early EOF inherited by accepted TCP connections.
func dgInterrupt(t *testing.T, tcp *net.TCPListener) {
	t.Helper()
	raw, err := tcp.SyscallConn()
	dgCheck(t, err)
	var inner error
	dgCheck(t, raw.Control(func(fd uintptr) {
		inner = unix.Shutdown(int(fd), unix.SHUT_RDWR)
		if inner == nil && unix.Shutdown(int(fd), unix.SHUT_RDWR) != unix.ENOTCONN {
			t.Error("failed to simulate tcp_done")
		}
	}))
	dgCheck(t, inner)
}

func TestSessionListenerIdentity(t *testing.T) {
	tcp := dgPinnedListener(t)
	defer tcp.Close()
	dgInterrupt(t, tcp)
	raw, err := tcp.SyscallConn()
	dgCheck(t, err)
	expected := tcp.Addr().(*net.TCPAddr).AddrPort()
	dgCheckReserved(t, expected, unix.SOCK_STREAM)
	dgCheck(t, raw.Control(func(fd uintptr) {
		for _, bad := range []netip.AddrPort{
			netip.AddrPortFrom(expected.Addr(), expected.Port()+1),
			netip.AddrPortFrom(netip.MustParseAddr("127.0.0.2"), expected.Port()),
			netip.AddrPortFrom(netip.IPv4Unspecified(), expected.Port()),
		} {
			if dgRestoreListener(int(fd), bad) {
				t.Error("accepted a different endpoint")
			}
		}
		on, err := unix.GetsockoptInt(int(fd), unix.SOL_SOCKET, unix.SO_ACCEPTCONN)
		if err != nil || on != 0 {
			t.Error("wrong endpoint caused listen")
		}
		if !dgRestoreListener(int(fd), expected) {
			t.Error("failed to restore same listener")
		}
	}))
	dgCheckReserved(t, expected, unix.SOCK_STREAM)
}

func dgCheckReserved(t *testing.T, addr netip.AddrPort, kind int) {
	t.Helper()
	fd, err := unix.Socket(unix.AF_INET, kind|unix.SOCK_CLOEXEC, 0)
	dgCheck(t, err)
	defer unix.Close(fd)
	dgCheck(t, unix.SetsockoptInt(fd, unix.SOL_SOCKET, unix.SO_REUSEADDR, 1))
	dgCheck(t, unix.SetsockoptInt(fd, unix.SOL_SOCKET, unix.SO_REUSEPORT, 1))
	if unix.Bind(fd, &unix.SockaddrInet4{Port: int(addr.Port()), Addr: addr.Addr().As4()}) != unix.EADDRINUSE {
		t.Fatal("address not reserved")
	}
}

func TestSessionInvalidUDP(t *testing.T) {
	for _, mode := range []string{"closed", "shared"} {
		t.Run(mode, func(t *testing.T) {
			s := dgNewSession(true)
			udp, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
			dgCheck(t, err)
			defer udp.Close()
			s.register(udp)
			if !s.change(false) {
				t.Fatal("pause failed")
			}
			dgCheckReserved(t, udp.LocalAddr().(*net.UDPAddr).AddrPort(), unix.SOCK_DGRAM)
			if mode == "closed" {
				dgCheck(t, udp.Close())
			} else {
				raw, err := udp.SyscallConn()
				dgCheck(t, err)
				var inner error
				dgCheck(t, raw.Control(func(fd uintptr) {
					inner = unix.SetsockoptInt(int(fd), unix.SOL_SOCKET, unix.SO_REUSEADDR, 1)
				}))
				dgCheck(t, inner)
			}
			var out strings.Builder
			s.monitor(strings.NewReader("R"), &out)
			if out.Len() != 0 || !s.stopped || s.epoch != nil {
				t.Fatal("resumed with invalid UDP socket")
			}
		})
	}
}

func TestSessionListenerStop(t *testing.T) {
	s := dgNewSession(true)
	raw, err := net.ListenTCP("tcp4", &net.TCPAddr{IP: net.IPv4(127, 0, 0, 1)})
	dgCheck(t, err)
	l := s.listener(raw)
	result := make(chan error, 1)
	go func() { _, err := l.Accept(); result <- err }()
	dgInterrupt(t, raw)
	dgWaitPaused(t, s)
	s.stop()
	dgCheck(t, l.Close())
	if !errors.Is(<-result, net.ErrClosed) {
		t.Error("shutdown failed to wake accept")
	}
}

func dgWaitPaused(t *testing.T, s *dgSession) {
	t.Helper()
	for until := time.Now().Add(time.Second); time.Now().Before(until); {
		s.mu.Lock()
		paused := s.epoch == nil && !s.stopped
		s.mu.Unlock()
		if paused {
			return
		}
		time.Sleep(time.Millisecond)
	}
	t.Fatal("listener error failed to pause session")
}

type dgUpstream struct {
	started chan context.Context
	release chan struct{}
}

func (*dgUpstream) Address() string { return "offline.test" }
func (*dgUpstream) Close() error    { return nil }
func (u *dgUpstream) Exchange(ctx context.Context, req *dns.Msg) (*dns.Msg, error) {
	if req.Question[0].Name == "held.test." {
		u.started <- ctx
		<-u.release // An upstream may ignore cancellation until after resume.
	}
	return new(dns.Msg).SetReply(req), nil
}

func TestSessionFlow(t *testing.T) {
	dgLive = dgNewSession(true)
	in, commands := io.Pipe()
	acks, out := io.Pipe()
	done := make(chan struct{})
	go func() {
		defer close(done)
		defer out.Close()
		dgLive.monitor(in, out)
	}()
	defer func() {
		_ = commands.Close()
		_ = acks.Close()
		<-done
	}()
	lines := bufio.NewReader(acks)
	send := func(command, expected string) {
		t.Helper()
		_, err := io.WriteString(commands, command)
		dgCheck(t, err)
		line, err := lines.ReadString('\n')
		dgCheck(t, err)
		if line != expected+"\n" {
			t.Fatalf("unexpected control ack %q", line)
		}
	}

	u := &dgUpstream{started: make(chan context.Context, 1), release: make(chan struct{})}
	release := sync.OnceFunc(func() { close(u.release) })
	defer release()
	p, err := New(&Config{Logger: slog.New(slog.DiscardHandler), UpstreamConfig: &UpstreamConfig{Upstreams: []upstream.Upstream{u}}})
	dgCheck(t, err)
	ctx := context.Background()
	// Match Android's exclusive FilePacketConn instead of dnsproxy's
	// ordinary listener, which enables both SO_REUSE options.
	udp, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	dgCheck(t, err)
	dgCheck(t, proxynetutil.UDPSetOptions(udp))
	tcp := dgPinnedListener(t)
	dgLive.register(udp)
	p.udpListen = []*net.UDPConn{udp}
	p.tcpListen = []net.Listener{dgLive.listener(tcp)}
	p.started = true
	p.serveListeners(ctx)
	defer p.Shutdown(ctx)

	adminStarted := make(chan struct{})
	admin := httptest.NewUnstartedServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/held" {
			close(adminStarted)
			<-r.Context().Done()
		}
		_, _ = io.WriteString(w, "ok")
	}))
	dgCheck(t, admin.Listener.Close())
	adminTCP := dgPinnedListener(t)
	admin.Listener = dgLive.listener(adminTCP)
	admin.StartTLS()
	defer admin.Close()
	client := admin.Client()
	client.Timeout = 2 * time.Second
	checkAdmin := func(path string) error {
		res, e := client.Get(admin.URL + path)
		if e != nil {
			return e
		}
		defer res.Body.Close()
		_, e = io.ReadAll(res.Body)
		return e
	}
	open := func(proto, addr string) *dns.Conn {
		t.Helper()
		c, e := net.DialTimeout(proto, addr, time.Second)
		dgCheck(t, e)
		t.Cleanup(func() { _ = c.Close() })
		dgCheck(t, c.SetDeadline(time.Now().Add(4*time.Second)))
		return &dns.Conn{Conn: c}
	}
	query := func(c *dns.Conn) {
		t.Helper()
		req := new(dns.Msg).SetQuestion("fresh.test.", dns.TypeA)
		dgCheck(t, c.WriteMsg(req))
		res, e := c.ReadMsg()
		dgCheck(t, e)
		if !res.Response || res.Id != req.Id || res.Rcode != dns.RcodeSuccess {
			t.Fatal("unexpected reply")
		}
	}
	datagram := open("udp4", udp.LocalAddr().String())
	stream := open("tcp4", tcp.Addr().String())
	query(datagram)
	query(stream)
	dgCheck(t, checkAdmin("/"))
	dgCheck(t, datagram.WriteMsg(new(dns.Msg).SetQuestion("held.test.", dns.TypeA)))
	pending := <-u.started
	adminErr := make(chan error, 1)
	go func() { adminErr <- checkAdmin("/held") }()
	<-adminStarted
	send("P", "DROIDDNS_PAUSED")
	if pending.Err() == nil {
		t.Fatal("upstream not canceled")
	}
	if <-adminErr == nil || checkAdmin("/") == nil {
		t.Fatal("HTTPS survived")
	}
	if _, err = stream.ReadMsg(); err == nil || errors.Is(err, os.ErrDeadlineExceeded) {
		t.Fatal("TCP survived")
	}
	// The zero-linger reset can reach the client before Dial returns.
	paused, err := net.DialTimeout("tcp4", tcp.Addr().String(), time.Second)
	if err == nil {
		defer paused.Close()
		dgCheck(t, paused.SetReadDeadline(time.Now().Add(time.Second)))
		var b [1]byte
		n, e := paused.Read(b[:])
		if n != 0 || (!errors.Is(e, io.EOF) && !errors.Is(e, unix.ECONNRESET)) {
			t.Fatal("TCP accepted while paused", e)
		}
	} else if !errors.Is(err, unix.ECONNRESET) {
		t.Fatal("unexpected paused dial error", err)
	}
	dgCheck(t, datagram.WriteMsg(new(dns.Msg).SetQuestion("paused.test.", dns.TypeA)))
	dgCheck(t, datagram.SetReadDeadline(time.Now().Add(75*time.Millisecond)))
	if _, err = datagram.ReadMsg(); !errors.Is(err, os.ErrDeadlineExceeded) {
		t.Fatal("paused UDP reply", err)
	}
	send("R", "DROIDDNS_RESUMED")
	release()
	dgCheck(t, datagram.SetReadDeadline(time.Now().Add(75*time.Millisecond)))
	if _, err = datagram.ReadMsg(); !errors.Is(err, os.ErrDeadlineExceeded) {
		t.Fatal("late UDP reply", err)
	}
	dgCheck(t, datagram.SetReadDeadline(time.Now().Add(time.Second)))
	query(datagram)
	query(open("tcp4", tcp.Addr().String()))
	dgCheck(t, checkAdmin("/"))
	for range 10 {
		send("P", "DROIDDNS_PAUSED")
		send("R", "DROIDDNS_RESUMED")
		query(datagram)
	}
	dnsTCP := tcp
	for _, order := range [][2]*net.TCPListener{{adminTCP, dnsTCP}, {dnsTCP, adminTCP}} {
		// Either listener can fail before the parent's P reaches us.
		dgInterrupt(t, order[0])
		dgWaitPaused(t, dgLive)
		send("P", "DROIDDNS_PAUSED")
		dgInterrupt(t, order[1])
		dgCheck(t, datagram.SetReadDeadline(time.Now().Add(50*time.Millisecond)))
		dgCheck(t, datagram.WriteMsg(new(dns.Msg).SetQuestion("paused.test.", dns.TypeA)))
		if _, err = datagram.ReadMsg(); !errors.Is(err, os.ErrDeadlineExceeded) {
			t.Fatal("UDP answered after listener loss")
		}
		send("R", "DROIDDNS_RESUMED")
		dgCheck(t, datagram.SetReadDeadline(time.Now().Add(time.Second)))
		query(datagram)
		query(open("tcp4", tcp.Addr().String()))
		dgCheck(t, checkAdmin("/"))
	}
}
