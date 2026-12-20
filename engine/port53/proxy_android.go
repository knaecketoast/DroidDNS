// SPDX-License-Identifier: GPL-3.0-only
package proxy

import (
	"context"
	"errors"
	"fmt"
	"net"
	"net/netip"
	"os"
	"sync/atomic"

	proxynetutil "github.com/AdguardTeam/dnsproxy/internal/netutil"
)

var (
	dgWait, dgCancel        = context.WithCancel(context.Background())
	dgClaimed               atomic.Bool
	dgListen                = os.Getenv("DROIDDNS_LISTEN")
	dgAddress, dgAddressErr = netip.ParseAddrPort(dgListen)
	dgSelection, dgValid    = dgParseTarget(dgListen, os.Getenv("DROIDDNS_SUBNET"), os.Getenv("DROIDDNS_BIND_IFACE"))
	dgLive                  = dgNewSession(DroidDNSPort53() && os.Getenv("DROIDDNS_RESUME") == "1")
)

// DroidDNSPort53 is immutable for the life of this Android process.
func DroidDNSPort53() bool {
	return dgAddressErr == nil && dgAddress.Port() == 53
}

// DroidDNSCancelBind releases Accept or the handshake before AGH shutdown
// attempts to acquire the locks held by Start. Also handles parent pipe EOF.
func DroidDNSCancelBind() {
	dgLive.stop()
	dgCancel()
}

func DroidDNSMonitor() { dgLive.monitor(os.Stdin, os.Stderr) }

// DroidDNSListenLAN wraps only the optional LAN admin TCP listener.
func DroidDNSListenLAN(address string) (net.Listener, error) {
	if dgLive == nil {
		return net.Listen("tcp", address)
	}
	tcp, err := dgListenTCP(address)
	if err != nil {
		return nil, err
	}
	return dgLive.listener(tcp), nil
}

func dgReadUDP(ctx context.Context, conn *net.UDPConn, b []byte, oob int) (int, netip.Addr, *net.UDPAddr, context.Context, error) {
	if dgLive == nil {
		n, local, remote, err := proxynetutil.UDPRead(conn, b, oob)
		return n, local, remote, ctx, err
	}
	for {
		e := dgLive.beginRead()
		n, local, remote, err := proxynetutil.UDPRead(conn, b, oob)
		if dgLive.admit(e, nil) {
			return n, local, remote, dgRequestContext{e.ctx, ctx}, err
		}
		if err != nil && !errors.Is(err, os.ErrDeadlineExceeded) {
			return 0, netip.Addr{}, nil, nil, err
		}
	}
}

func dgBindError(err error) error {
	if errors.Is(err, os.ErrDeadlineExceeded) || errors.Is(err, context.DeadlineExceeded) {
		fmt.Fprintln(os.Stderr, "DROIDDNS_BIND_TIMEOUT")
	} else {
		fmt.Fprintln(os.Stderr, "DROIDDNS_BIND_FAILED")
	}
	return dgRejected
}

// DroidDNSValidateBind refuses a missing or invalid target before AGH can
// substitute a YAML default. The ordinary 8053 path keeps its own validation.
func DroidDNSValidateBind(plain, extra bool) error {
	if dgAddressErr == nil && dgAddress.Port() == 8053 && os.Getenv("DROIDDNS_BIND_IFACE") == "" {
		return nil
	}
	if !dgValid || !plain || extra || os.Getenv("DROIDDNS_PROOF_KEY") == "" {
		return dgBindError(dgRejected)
	}
	return nil
}

func (p *Proxy) dgStart(ctx context.Context) error {
	d := dgSelection
	if !dgValid || !dgClaimed.CompareAndSwap(false, true) || dgWait.Err() != nil ||
		len(p.udpListenAddr) != 1 || len(p.tcpListenAddr) != 1 ||
		p.udpListenAddr[0] == nil || p.tcpListenAddr[0] == nil ||
		p.udpListenAddr[0].String() != d.listen.String() || p.tcpListenAddr[0].String() != d.listen.String() ||
		len(p.tlsListenAddr) != 0 || len(p.quicListenAddr) != 0 ||
		len(p.dnsCryptTCPListenAddr) != 0 || len(p.dnsCryptUDPListenAddr) != 0 ||
		(p.httpConf != nil && len(p.httpConf.ListenAddresses) != 0) {
		return dgBindError(dgRejected)
	}
	stop := context.AfterFunc(ctx, dgCancel)
	defer stop()
	packet, listener, err := d.sockets(dgWait)
	if err != nil {
		return dgBindError(err)
	}
	udp, udpOK := packet.(*net.UDPConn)
	tcp, tcpOK := listener.(*net.TCPListener)
	if !udpOK || !tcpOK || udp.LocalAddr().String() != d.listen.String() || tcp.Addr().String() != d.listen.String() ||
		(p.udpBufferSize > 0 && udp.SetReadBuffer(p.udpBufferSize) != nil) ||
		proxynetutil.UDPSetOptions(udp) != nil || dgWait.Err() != nil || ctx.Err() != nil {
		_ = packet.Close()
		_ = listener.Close()
		return dgBindError(dgRejected)
	}
	if dgLive != nil {
		dgLive.register(udp)
	}
	p.udpListen = []*net.UDPConn{udp}
	p.tcpListen = []net.Listener{dgLive.listener(tcp)}
	fmt.Fprintln(os.Stderr, "DROIDDNS_BIND_OK")
	return nil
}
