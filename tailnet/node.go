// Command tailnet is an app's own place on the user's tailnet: tsnet, Tailscale's own library for a node inside a
// program, as a native library the app loads (libtailnet.so, built by scripts/build-tailnet.sh). All it adds is what
// Android needs: a way in from Kotlin (jni.c, TailnetNative.kt) and news of the phone's network (interfaces.go).
// Chompy and Flock have the same copy of it.
package main

/*
#include <stdint.h>
#include <stdlib.h>
*/
import "C"

import (
	"context"
	"encoding/json"
	"fmt"
	"net"
	"os"
	"strconv"
	"sync"
	"time"
	"unicode/utf8"

	"tailscale.com/envknob"
	_ "tailscale.com/feature/androidbin" // DNS as Android has it, with no /etc/resolv.conf
	"tailscale.com/ipn"
	"tailscale.com/net/netmon"
	"tailscale.com/tsnet"
)

const (
	statusTimeout = 5 * time.Second
	// How long signing out waits for Tailscale to hear of it.
	logoutTimeout = 10 * time.Second
)

type node struct {
	srv  *tsnet.Server
	stop context.CancelFunc
	// Holds one value when the status may have changed since it was last taken. Closed when the node is.
	changes chan struct{}

	mu        sync.Mutex
	lastError string // since it last ran: Tailscale says each only once
}

// Nodes by the number Kotlin knows them by. One that is signing out may overlap the next.
var (
	nodesMu sync.Mutex
	nodes   = map[int64]*node{}
	lastID  int64
)

func nodeFor(id C.int64_t) *node {
	nodesMu.Lock()
	defer nodesMu.Unlock()
	return nodes[int64(id)]
}

func remove(id C.int64_t) *node {
	nodesMu.Lock()
	defer nodesMu.Unlock()
	n := nodes[int64(id)]
	delete(nodes, int64(id))
	return n
}

var prepare = sync.OnceFunc(func() {
	netmon.RegisterInterfaceGetter(interfaces)
	// Tailscale's own switch for not sending it this node's diagnostic logs. It tells Tailscale so, whose support
	// can't then look into a problem with the node.
	envknob.SetNoLogsNoSupport()
})

type started struct {
	ID       int64  `json:"id"`
	Port     int    `json:"port"`
	Password string `json:"password"`
	Error    string `json:"error,omitempty"`
}

// tailnetStart starts a node that keeps its identity in dir and answers with a started, as JSON. The proxy is
// tsnet's own: SOCKS5 on 127.0.0.1, for the user "tsnet" with the password, which is new each time.
//
//export tailnetStart
func tailnetStart(dir, name *C.char) *C.char {
	prepare()
	home := C.GoString(dir)
	if err := os.MkdirAll(home, 0o700); err != nil {
		return reply(started{Error: err.Error()})
	}
	// Tailscale looks for somewhere to keep things, and an app has no home directory. Its own app sets these too.
	os.Setenv("HOME", home)
	os.Setenv("XDG_CACHE_HOME", home)
	os.Setenv("XDG_CONFIG_HOME", home)
	n := &node{
		srv: &tsnet.Server{
			Dir:      home,
			Hostname: C.GoString(name),
			UserLogf: func(string, ...any) {}, // it would log the sign-in page's address
		},
		changes: make(chan struct{}, 1),
	}
	addr, password, _, err := n.srv.Loopback() // starts the node
	if err != nil {
		n.srv.Close()
		return reply(started{Error: err.Error()})
	}
	_, portText, _ := net.SplitHostPort(addr)
	port, _ := strconv.Atoi(portText)

	ctx, cancel := context.WithCancel(context.Background())
	n.stop = cancel
	go n.watch(ctx)

	nodesMu.Lock()
	defer nodesMu.Unlock()
	lastID++
	nodes[lastID] = n
	return reply(started{ID: lastID, Port: port, Password: password})
}

// watch marks a change whenever Tailscale says something that the status shows.
func (n *node) watch(ctx context.Context) {
	defer close(n.changes)
	for ctx.Err() == nil {
		n.watchOnce(ctx)
		select {
		case <-ctx.Done():
		case <-time.After(time.Second):
		}
	}
}

func (n *node) watchOnce(ctx context.Context) {
	lc, err := n.srv.LocalClient()
	if err != nil {
		return
	}
	watcher, err := lc.WatchIPNBus(ctx, ipn.NotifyInitialState)
	if err != nil {
		return
	}
	defer watcher.Close()
	for {
		note, err := watcher.Next()
		if err != nil {
			return
		}
		n.mu.Lock()
		if note.ErrMessage != nil {
			n.lastError = *note.ErrMessage
		}
		if note.State != nil && *note.State == ipn.Running {
			n.lastError = ""
		}
		n.mu.Unlock()
		if note.State != nil || note.SelfChange != nil || note.LoginFinished != nil || note.BrowseToURL != nil || note.ErrMessage != nil {
			select {
			case n.changes <- struct{}{}:
			default:
			}
		}
	}
}

// tailnetAwaitChange waits until the status may have changed, and answers 0 once the node is closed.
//
//export tailnetAwaitChange
func tailnetAwaitChange(id C.int64_t) C.int {
	n := nodeFor(id)
	if n == nil {
		return 0
	}
	if _, open := <-n.changes; !open {
		return 0
	}
	return 1
}

type status struct {
	State   string   `json:"state"` // ipn.State's name
	AuthURL string   `json:"authUrl,omitempty"`
	IPs     []string `json:"ips"`
	Error   string   `json:"error,omitempty"`
}

// tailnetStatus answers with a status, as JSON.
//
//export tailnetStatus
func tailnetStatus(id C.int64_t) *C.char {
	n := nodeFor(id)
	if n == nil {
		return reply(status{State: "Stopped", IPs: []string{}})
	}
	out := status{IPs: []string{}}
	n.mu.Lock()
	out.Error = n.lastError
	n.mu.Unlock()
	ctx, cancel := context.WithTimeout(context.Background(), statusTimeout)
	defer cancel()
	lc, err := n.srv.LocalClient()
	if err != nil {
		out.Error = err.Error()
		return reply(out)
	}
	st, err := lc.StatusWithoutPeers(ctx)
	if err != nil {
		out.Error = err.Error()
		return reply(out)
	}
	out.State, out.AuthURL = st.BackendState, st.AuthURL
	for _, ip := range st.TailscaleIPs {
		out.IPs = append(out.IPs, ip.String())
	}
	return reply(out)
}

// tailnetNetworkChanged says which network the phone uses now, or none with an empty name, as Tailscale's own
// Android app does: an app can't see that for itself, so without it connections stay on a network that is gone.
//
//export tailnetNetworkChanged
func tailnetNetworkChanged(id C.int64_t, interfaceName, gateway *C.char) {
	netmon.UpdateLastKnownDefaultRouteInterface(C.GoString(interfaceName))
	netmon.UpdateLastKnownDefaultGateway(C.GoString(gateway))
	if n := nodeFor(id); n != nil {
		if monitor, ok := n.srv.Sys().NetMon.GetOK(); ok {
			monitor.InjectEvent()
		}
	}
}

//export tailnetClose
func tailnetClose(id C.int64_t) {
	if n := remove(id); n != nil {
		n.close()
	}
}

// tailnetLogout takes the device off its tailnet and closes the node. It answers what went wrong, or nothing.
//
//export tailnetLogout
func tailnetLogout(id C.int64_t) *C.char {
	n := remove(id)
	if n == nil {
		return C.CString("")
	}
	defer n.close()
	ctx, cancel := context.WithTimeout(context.Background(), logoutTimeout)
	defer cancel()
	lc, err := n.srv.LocalClient()
	if err == nil {
		err = lc.Logout(ctx)
	}
	if err != nil {
		return C.CString(ascii(err.Error()))
	}
	return C.CString("")
}

func (n *node) close() {
	n.stop()
	n.srv.Close()
}

// reply is v as JSON, for the caller to free.
func reply(v any) *C.char {
	b, err := json.Marshal(v)
	if err != nil {
		return C.CString("{}")
	}
	return C.CString(ascii(string(b)))
}

// ascii escapes what isn't, as JSON does: JNI's strings aren't quite UTF-8.
func ascii(s string) string {
	out := make([]byte, 0, len(s))
	for _, r := range s {
		switch {
		case r < utf8.RuneSelf:
			out = append(out, byte(r))
		case r > 0xffff:
			out = append(out, '?')
		default:
			out = fmt.Appendf(out, "%cu%04x", 92, r)
		}
	}
	return string(out)
}

func main() {}
