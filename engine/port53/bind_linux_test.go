// SPDX-License-Identifier: GPL-3.0-only
// Offline Linux host integration tests, no Android device, root or IP binds.
// Include bind_android.go and target.go explicitly in the go test file list.
package proxy

import (
	"bufio"
	"context"
	"errors"
	"net"
	"os"
	"strconv"
	"testing"
	"time"
)

func TestBindAbort(t *testing.T) {
	if os.Getuid() != 65534 {
		t.Skip("requires an isolated unprivileged nobody account")
	}
	d, ok := dgParseTarget("192.168.3.15:53", "192.168.3.0/24", "wlan0")
	if !ok {
		t.Fatal("target")
	}
	address := &net.UnixAddr{Name: "@io.droiddns.app.bind53." + strconv.Itoa(os.Getuid()), Net: "unix"}
	for _, scenario := range []string{"parent-cancel", "untrusted-peer", "cancel-again"} {
		t.Run(scenario, func(t *testing.T) {
			ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
			defer cancel()
			reader, writer, err := os.Pipe()
			if err != nil {
				t.Fatal(err)
			}
			defer reader.Close()
			defer writer.Close()
			original := os.Stderr
			os.Stderr = writer
			defer func() { os.Stderr = original }()
			done := make(chan error, 1)
			go func() {
				packet, listener, err := d.sockets(ctx)
				if packet != nil || listener != nil {
					t.Error("unexpected DNS sockets")
				}
				done <- err
			}()
			if err = reader.SetReadDeadline(time.Now().Add(time.Second)); err != nil {
				t.Fatal(err)
			}
			line, err := bufio.NewReader(reader).ReadString('\n')
			if err != nil || line != "DROIDDNS_BIND_WAIT\n" {
				t.Fatal("missing acceptor")
			}
			if scenario == "untrusted-peer" {
				c, err := net.DialUnix("unix", nil, address)
				if err != nil {
					t.Fatal(err)
				}
				defer c.Close()
				if err = c.SetDeadline(time.Now().Add(time.Second)); err != nil {
					t.Fatal(err)
				}
				var b [1]byte
				if n, _, _, _, e := c.ReadMsgUnix(b[:], nil); n != 0 || e == nil {
					t.Fatal("data sent to untrusted peer")
				}
			} else {
				cancel()
			}
			select {
			case err := <-done:
				if err == nil || (scenario == "untrusted-peer" && !errors.Is(err, dgRejected)) {
					t.Fatal("expected rejection")
				}
			case <-time.After(time.Second):
				t.Fatal("cancellation did not unblock accept")
			}
			rebound, err := net.ListenUnix("unix", address)
			if err != nil {
				t.Fatal("listener leaked")
			}
			_ = rebound.Close()
		})
	}
}
