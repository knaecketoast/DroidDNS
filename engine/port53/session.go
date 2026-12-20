// SPDX-License-Identifier: GPL-3.0-only
package proxy

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"net/netip"
	"os"
	"sync"
	"syscall"
	"time"
	"unsafe"

	"golang.org/x/sys/unix"
)

// Each admitted request carries its original generation all the way to
// the response. A reply is never authorized by a later resume.
type dgEpoch struct {
	ctx    context.Context
	cancel context.CancelFunc
}

type dgEpochKey struct{}

func dgNewEpoch() *dgEpoch {
	e := &dgEpoch{}
	e.ctx, e.cancel = context.WithCancel(context.WithValue(context.Background(), dgEpochKey{}, e))
	return e
}

// dnsproxy starts listeners with context.WithoutCancel. Keep their values
// (e.g. the AGH logger) while using the generation for cancellation.
type dgRequestContext struct {
	context.Context
	listener context.Context
}

func (c dgRequestContext) Value(key any) any {
	if v := c.Context.Value(key); v != nil {
		return v
	}
	return c.listener.Value(key)
}

type dgSocket interface {
	syscall.Conn
	SetDeadline(time.Time) error
}

// dgSession is process-local. Only the private parent pipe can resume it.
// The nil receiver preserves the normal listeners and stdin shutdown path.
type dgSession struct {
	mu      sync.Mutex
	io      sync.WaitGroup
	epoch   *dgEpoch // nil while paused or stopping
	stopped bool
	resumed chan struct{} // closed only by a successful explicit R
	sockets []dgSocket
	clients map[*net.TCPConn]struct{}
}

func dgNewSession(enabled bool) *dgSession {
	if !enabled {
		return nil
	}
	return &dgSession{epoch: dgNewEpoch(), clients: make(map[*net.TCPConn]struct{})}
}

func (s *dgSession) monitor(in io.Reader, out io.Writer) {
	var cmd [1]byte
	if s == nil {
		_, _ = in.Read(cmd[:])
		return
	}
	defer s.stop()
	for {
		n, err := in.Read(cmd[:])
		if err != nil || n != 1 {
			return
		}
		var line string
		switch cmd[0] {
		case 'P':
			line = "DROIDDNS_PAUSED"
		case 'R':
			line = "DROIDDNS_RESUMED"
		default:
			return
		}
		if !s.change(cmd[0] == 'R') {
			return
		}
		if _, err = fmt.Fprintln(out, line); err != nil {
			return
		}
	}
}

func (s *dgSession) stop() {
	if s == nil {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	s.stopped = true
	s.revoke()
	// Interrupt any previously authorized datagram write on EOF as well.
	// AGH's normal signal handler owns the actual listener shutdown.
	for _, sock := range s.sockets {
		if udp, ok := sock.(*net.UDPConn); ok {
			_ = udp.SetWriteDeadline(time.Now())
		}
	}
}

// Called with mu held. Close the underlying sockets, including the ones
// below TLS, so even blocked writes and keep-alive connections are cut off.
func (s *dgSession) revoke() {
	if s.epoch != nil {
		s.epoch.cancel()
		s.epoch = nil
		s.resumed = make(chan struct{})
	}
	for c := range s.clients {
		_ = c.SetLinger(0)
		_ = c.Close()
		delete(s.clients, c)
	}
}

func (s *dgSession) change(resume bool) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.changeLocked(resume)
}

func (s *dgSession) changeLocked(resume bool) bool {
	if s.stopped {
		return false
	}
	if resume == (s.epoch != nil) {
		return true
	}
	s.revoke()
	// No new I/O can enter while mu is held. Wake the old reads and
	// accepts (and any blocked UDP write) before resetting their deadlines.
	for _, sock := range s.sockets {
		if sock.SetDeadline(time.Now()) != nil {
			return false
		}
	}
	s.io.Wait()
	for _, sock := range s.sockets {
		if resume && !dgDiscard(sock) || sock.SetDeadline(time.Time{}) != nil {
			return false
		}
	}
	if resume {
		s.epoch = dgNewEpoch()
		close(s.resumed)
		s.resumed = nil
	}
	return true
}

// Verify the kernel endpoint against the address Go cached at startup.
// Neither a moved binding nor a socket shared with a second server is safe.
func dgBound(fd int, expected netip.AddrPort, kind int) bool {
	addr, err := unix.Getsockname(fd)
	v4, ok := addr.(*unix.SockaddrInet4)
	if err != nil || !ok || v4.Port == 0 || v4.Port != int(expected.Port()) ||
		netip.AddrFrom4(v4.Addr) != expected.Addr() || expected.Addr().IsUnspecified() {
		return false
	}
	if _, err = unix.Getpeername(fd); err != unix.ENOTCONN {
		return false
	}
	for option, want := range map[int]int{unix.SO_TYPE: kind, unix.SO_REUSEPORT: 0, unix.SO_REUSEADDR: 0} {
		got, e := unix.GetsockoptInt(fd, unix.SOL_SOCKET, option)
		if e != nil || got != want {
			return false
		}
	}
	return true
}

// Android netd may abort all TCP sockets on an address when that address
// disappears, including listeners. Never create or bind a replacement.
// Only an explicit resume can restart listening on the original socket.
func dgRestoreListener(fd int, expected netip.AddrPort) bool {
	if !dgBound(fd, expected, unix.SOCK_STREAM) {
		return false
	}
	on, err := unix.GetsockoptInt(fd, unix.SOL_SOCKET, unix.SO_ACCEPTCONN)
	if err != nil {
		return false
	}
	if on == 0 {
		// tcp_abort can leave ECONNABORTED pending on this descriptor.
		pending, err := unix.GetsockoptInt(fd, unix.SOL_SOCKET, unix.SO_ERROR)
		if err != nil || (pending != 0 && !dgListenerLost(syscall.Errno(pending))) {
			return false
		}
		// tcp_done sets both shutdown bits. Starting listen alone leaves
		// accepted sockets with an immediate EOF. Linux's AF_UNSPEC
		// disconnect clears those bits without contacting any peer.
		// unix.Connect has no AF_UNSPEC sockaddr implementation.
		addr := unix.RawSockaddrInet4{Family: unix.AF_UNSPEC}
		_, _, errno := unix.Syscall(unix.SYS_CONNECT, uintptr(fd), uintptr(unsafe.Pointer(&addr)), unix.SizeofSockaddrInet4)
		if errno != 0 || !dgBound(fd, expected, unix.SOCK_STREAM) || unix.Listen(fd, 32) != nil {
			return false
		}
		on, err = unix.GetsockoptInt(fd, unix.SOL_SOCKET, unix.SO_ACCEPTCONN)
		if err != nil {
			return false
		}
	}
	return on == 1 && dgBound(fd, expected, unix.SOCK_STREAM)
}

// Go enables SO_REUSEADDR for TCP by default. Keep the optional HTTPS
// listener exclusive during a pause, even if netd stops listening on it.
func dgListenTCP(address string) (*net.TCPListener, error) {
	conf := net.ListenConfig{Control: func(_, _ string, raw syscall.RawConn) error {
		var optErr error
		err := raw.Control(func(fd uintptr) {
			optErr = unix.SetsockoptInt(int(fd), unix.SOL_SOCKET, unix.SO_REUSEADDR, 0)
		})
		if err != nil {
			return err
		}
		return optErr
	}}
	l, err := conf.Listen(context.Background(), "tcp4", address)
	if err != nil {
		return nil, err
	}
	return l.(*net.TCPListener), nil
}

// Readers normally drain and discard throughout a pause. Also empty any
// backlog when a reader was waiting for a request slot or not yet started.
// Limit work under sustained traffic and fail closed on errors or overflow.
func dgDiscard(sock dgSocket) bool {
	raw, err := sock.SyscallConn()
	if err != nil {
		return false
	}
	drained := false
	err = raw.Control(func(fd uintptr) {
		flags, e := unix.FcntlInt(fd, unix.F_GETFL, 0)
		if e != nil || flags&unix.O_NONBLOCK == 0 {
			return
		}
		switch c := sock.(type) {
		case *net.TCPListener:
			addr := c.Addr().(*net.TCPAddr).AddrPort()
			if !dgRestoreListener(int(fd), netip.AddrPortFrom(addr.Addr().Unmap(), addr.Port())) {
				return
			}
		case *net.UDPConn:
			addr := c.LocalAddr().(*net.UDPAddr).AddrPort()
			if !dgBound(int(fd), netip.AddrPortFrom(addr.Addr().Unmap(), addr.Port()), unix.SOCK_DGRAM) {
				return
			}
		default:
			return
		}
		var b [1]byte
		for range 8192 {
			switch sock.(type) {
			case *net.UDPConn:
				_, _, e = unix.Recvfrom(int(fd), b[:], unix.MSG_DONTWAIT)
			case *net.TCPListener:
				var c int
				c, _, e = unix.Accept4(int(fd), unix.SOCK_NONBLOCK|unix.SOCK_CLOEXEC)
				if e == nil {
					_ = unix.Close(c)
				}
			default:
				return
			}
			if e == unix.EAGAIN {
				drained = true
				return
			}
			if e != nil && e != unix.EINTR && e != unix.ECONNABORTED {
				return
			}
		}
	})
	return err == nil && drained
}

func (s *dgSession) register(sock dgSocket) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.sockets = append(s.sockets, sock)
}

func (s *dgSession) beginRead() *dgEpoch {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.io.Add(1)
	return s.epoch
}

// Complete the I/O before taking mu. A transition may already hold mu
// while waiting for the last blocked read to return.
func (s *dgSession) admit(e *dgEpoch, c *net.TCPConn) bool {
	s.io.Done()
	s.mu.Lock()
	defer s.mu.Unlock()
	if e == nil || e != s.epoch {
		return false
	}
	if c != nil {
		s.clients[c] = struct{}{}
	}
	return true
}

func (s *dgSession) beginUDPWrite(ctx context.Context, conn *net.UDPConn) bool {
	e, _ := ctx.Value(dgEpochKey{}).(*dgEpoch)
	s.mu.Lock()
	defer s.mu.Unlock()
	if e == nil || e != s.epoch || ctx.Err() != nil ||
		conn.SetWriteDeadline(time.Now().Add(time.Second)) != nil {
		return false
	}
	s.io.Add(1)
	return true
}

type dgListener struct {
	*net.TCPListener
	session *dgSession
	closed  chan struct{}
	once    sync.Once
}

func (s *dgSession) listener(l net.Listener) net.Listener {
	if s == nil {
		return l
	}
	// Both callers create a plain TCP listener. Never fall through to an
	// unguarded listener if a future integration changes this invariant.
	tcp := l.(*net.TCPListener)
	s.register(tcp)
	return &dgListener{TCPListener: tcp, session: s, closed: make(chan struct{})}
}

func (l *dgListener) Close() error {
	l.once.Do(func() { close(l.closed) })
	return l.TCPListener.Close()
}

func dgListenerLost(err error) bool {
	var code syscall.Errno
	if !errors.As(err, &code) {
		return false
	}
	switch code {
	case unix.EINVAL, unix.ECONNABORTED, unix.ECONNRESET, unix.EADDRNOTAVAIL,
		unix.ENETDOWN, unix.ENETRESET, unix.ENETUNREACH, unix.ENODEV, unix.ENONET,
		unix.EHOSTDOWN, unix.EHOSTUNREACH, unix.ETIMEDOUT:
		return true
	}
	return false
}

// A lost listener can precede the Android callback. Pause all LAN traffic
// immediately, without injecting an unsolicited ACK into the parent pipe.
// Disregard a stale error from a read interrupted by a completed resume.
func (l *dgListener) waitForResume(e *dgEpoch) error {
	s := l.session
	s.mu.Lock()
	if e != nil && e == s.epoch && !s.changeLocked(false) {
		s.stopped = true
	}
	ready := s.resumed
	s.mu.Unlock()
	if ready == nil {
		return nil
	}
	select {
	case <-ready:
		return nil
	case <-l.closed:
		return net.ErrClosed
	}
}

func (l *dgListener) Accept() (net.Conn, error) {
	for {
		e := l.session.beginRead()
		c, err := l.TCPListener.AcceptTCP()
		ok := l.session.admit(e, c)
		if err != nil {
			if !ok && errors.Is(err, os.ErrDeadlineExceeded) {
				continue
			}
			if dgListenerLost(err) {
				if err = l.waitForResume(e); err != nil {
					return nil, err
				}
				continue
			}
			return nil, err
		}
		if ok {
			return &dgConn{Conn: c, session: l.session, epoch: e}, nil
		}
		_ = c.SetLinger(0)
		_ = c.Close()
	}
}

// Expose only net.Conn, not TCPConn's optional zero-copy methods.
type dgConn struct {
	net.Conn
	session *dgSession
	epoch   *dgEpoch
}

func (c *dgConn) Read(p []byte) (int, error) {
	n, err := c.Conn.Read(p)
	if c.epoch.ctx.Err() != nil {
		return 0, net.ErrClosed
	}
	return n, err
}

func (c *dgConn) Write(p []byte) (int, error) {
	if c.epoch.ctx.Err() != nil {
		return 0, net.ErrClosed
	}
	return c.Conn.Write(p)
}

func (c *dgConn) Close() error {
	c.session.mu.Lock()
	defer c.session.mu.Unlock()
	delete(c.session.clients, c.Conn.(*net.TCPConn))
	return c.Conn.Close()
}
