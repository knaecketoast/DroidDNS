// SPDX-License-Identifier: GPL-3.0-only
// Added to the pinned dnsproxy package by the Android-only build overlay.
package proxy

import (
	"encoding/binary"
	"net/netip"
	"regexp"
)

type dgTarget struct {
	listen netip.AddrPort
	prefix netip.Prefix
	iface  string
}

var dgIface = regexp.MustCompile(`^[A-Za-z0-9_.-]{1,15}$`)

func dgParseTarget(listen, subnet, iface string) (dgTarget, bool) {
	ap, err := netip.ParseAddrPort(listen)
	if err != nil || ap.String() != listen || ap.Port() != 53 ||
		!ap.Addr().Is4() || !ap.Addr().IsPrivate() ||
		!dgIface.MatchString(iface) || iface == "." || iface == ".." {
		return dgTarget{}, false
	}
	p, err := netip.ParsePrefix(subnet)
	if err != nil || p.Bits() < 16 || p.Bits() > 30 || p.Masked().String() != subnet ||
		!p.Contains(ap.Addr()) {
		return dgTarget{}, false
	}
	ip := ap.Addr().As4()
	mask := uint32(1)<<(32-p.Bits()) - 1
	host := binary.BigEndian.Uint32(ip[:]) & mask
	if host == 0 || host == mask {
		return dgTarget{}, false
	}
	return dgTarget{ap, p, iface}, true
}

func (d dgTarget) request() string {
	return netip.PrefixFrom(d.listen.Addr(), d.prefix.Bits()).String() + " " + d.iface + "\n"
}
