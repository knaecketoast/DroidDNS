// SPDX-License-Identifier: GPL-3.0-only
// This code never starts a helper. The Android app's own process owns both
// sockets throughout. The only incoming descriptor is a read-only identity.
package proxy

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"os"
	"path/filepath"
	"runtime"
	"strconv"
	"time"

	"golang.org/x/sys/unix"
)

var dgRejected = errors.New("bind rejected")

func dgVerifyPeer(peer *net.UnixConn) bool {
	raw, err := peer.SyscallConn()
	if err != nil {
		return false
	}
	valid := false
	err = raw.Control(func(fd uintptr) {
		cred, e := unix.GetsockoptUcred(int(fd), unix.SOL_SOCKET, unix.SO_PEERCRED)
		valid = e == nil && cred != nil && cred.Uid == 0 && cred.Pid > 1 &&
			cred.Pid < 4194304 && int(cred.Pid) != os.Getpid()
	})
	return err == nil && valid
}

func dgHello(peer *net.UnixConn) error {
	if !dgVerifyPeer(peer) {
		return dgRejected
	}
	var marker [2]byte
	control := make([]byte, unix.CmsgSpace(4))
	n, oob, flags, _, err := peer.ReadMsgUnix(marker[:], control)
	if err != nil {
		return err
	}
	// Close even unexpected descriptors, including two that can fit in the
	// alignment padding of a single 64-bit control message.
	msgs, err := unix.ParseSocketControlMessage(control[:oob])
	if err != nil {
		return dgRejected
	}
	var files []*os.File
	for i := range msgs {
		fds, e := unix.ParseUnixRights(&msgs[i])
		if e != nil {
			return dgRejected
		}
		for _, fd := range fds {
			f := os.NewFile(uintptr(fd), "helper")
			defer f.Close()
			files = append(files, f)
		}
	}
	if n != 1 || marker[0] != 'H' || flags&(unix.MSG_CTRUNC|unix.MSG_TRUNC) != 0 ||
		len(msgs) != 1 || len(files) != 1 {
		return dgRejected
	}
	mode, err := unix.FcntlInt(files[0].Fd(), unix.F_GETFL, 0)
	if err != nil || mode&(unix.O_PATH|unix.O_ACCMODE) != unix.O_RDONLY {
		return dgRejected
	}
	info, err := files[0].Stat()
	if err != nil || !info.Mode().IsRegular() {
		return dgRejected
	}
	exe, err := os.Executable()
	if err != nil || !filepath.IsAbs(exe) || filepath.Base(exe) != "libadguardhome.so" {
		return dgRejected
	}
	want, err := os.Lstat(filepath.Join(filepath.Dir(exe), "libdgbind.so"))
	if err != nil || !want.Mode().IsRegular() || !os.SameFile(info, want) {
		return dgRejected
	}
	return nil
}

func (d dgTarget) exchange(ctx context.Context, udp, tcp *os.File) error {
	uid := os.Getuid()
	if uid < 10000 || uid != os.Geteuid() {
		return dgRejected
	}
	addr := &net.UnixAddr{Name: "@io.droiddns.app.bind53." + strconv.Itoa(uid), Net: "unix"}
	server, err := net.ListenUnix("unix", addr)
	if err != nil {
		return err
	}
	defer server.Close()
	stop := context.AfterFunc(ctx, func() { _ = server.Close() })
	defer stop()
	deadline := time.Now().Add(40 * time.Second)
	if err = server.SetDeadline(deadline); err != nil {
		return err
	}
	fmt.Fprintln(os.Stderr, "DROIDDNS_BIND_WAIT")
	peer, err := server.AcceptUnix()
	if err != nil {
		return err
	}
	_ = server.Close()
	defer peer.Close()
	stopPeer := context.AfterFunc(ctx, func() { _ = peer.Close() })
	defer stopPeer()
	if shorter := time.Now().Add(4 * time.Second); shorter.Before(deadline) {
		deadline = shorter
	}
	if err = peer.SetDeadline(deadline); err != nil {
		return err
	}
	if err = dgHello(peer); err != nil {
		return err
	}
	rights := unix.UnixRights(int(udp.Fd()), int(tcp.Fd()))
	n, oob, err := peer.WriteMsgUnix([]byte{'B'}, rights, nil)
	runtime.KeepAlive(udp)
	runtime.KeepAlive(tcp)
	if err != nil {
		return err
	}
	if n != 1 || oob != len(rights) {
		return dgRejected
	}
	req := d.request()
	n, err = io.WriteString(peer, req)
	if err != nil {
		return err
	}
	if n != len(req) {
		return dgRejected
	}
	// No ancillary data accepted here. The kernel discards any rights
	// without installing them when the control buffer is empty.
	var ack [2]byte
	n, _, flags, _, err := peer.ReadMsgUnix(ack[:], nil)
	if err != nil {
		return err
	}
	if n != 1 || ack[0] != 'K' || flags&(unix.MSG_CTRUNC|unix.MSG_TRUNC) != 0 {
		return dgRejected
	}
	n, _, flags, _, err = peer.ReadMsgUnix(ack[:], nil)
	if err != nil && !errors.Is(err, io.EOF) {
		return err
	}
	if n != 0 || !errors.Is(err, io.EOF) || flags&(unix.MSG_CTRUNC|unix.MSG_TRUNC) != 0 {
		return dgRejected
	}
	return ctx.Err()
}

func (d dgTarget) checkSocket(fd, kind int) bool {
	addr, err := unix.Getsockname(fd)
	sa, ok := addr.(*unix.SockaddrInet4)
	if err != nil || !ok || sa.Port != 53 || sa.Addr != d.listen.Addr().As4() {
		return false
	}
	if _, err = unix.Getpeername(fd); err != unix.ENOTCONN {
		return false
	}
	for option, want := range map[int]int{unix.SO_TYPE: kind, unix.SO_REUSEPORT: 0, unix.SO_REUSEADDR: 0, unix.SO_ACCEPTCONN: 0} {
		got, e := unix.GetsockoptInt(fd, unix.SOL_SOCKET, option)
		if e != nil || got != want {
			return false
		}
	}
	return true
}

func (d dgTarget) sockets(ctx context.Context) (net.PacketConn, net.Listener, error) {
	udpFD, err := unix.Socket(unix.AF_INET, unix.SOCK_DGRAM|unix.SOCK_CLOEXEC, unix.IPPROTO_UDP)
	if err != nil {
		return nil, nil, err
	}
	udp := os.NewFile(uintptr(udpFD), "udp")
	defer udp.Close()
	tcpFD, err := unix.Socket(unix.AF_INET, unix.SOCK_STREAM|unix.SOCK_CLOEXEC, unix.IPPROTO_TCP)
	if err != nil {
		return nil, nil, err
	}
	tcp := os.NewFile(uintptr(tcpFD), "tcp")
	defer tcp.Close()
	if err = d.exchange(ctx, udp, tcp); err != nil {
		return nil, nil, err
	}
	if !d.checkSocket(udpFD, unix.SOCK_DGRAM) || !d.checkSocket(tcpFD, unix.SOCK_STREAM) {
		return nil, nil, dgRejected
	}
	if err = unix.Listen(tcpFD, 32); err != nil {
		return nil, nil, err
	}
	packet, err := net.FilePacketConn(udp)
	if err != nil {
		return nil, nil, err
	}
	listener, err := net.FileListener(tcp)
	if err != nil {
		_ = packet.Close()
		return nil, nil, err
	}
	return packet, listener, nil
}
