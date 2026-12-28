package main

// Android refuses apps the netlink request behind Go's net.Interfaces, which Tailscale would list the phone's networks
// with. Android's own getifaddrs works without it.

/*
#include <ifaddrs.h>
#include <net/if.h>
#include <netinet/in.h>
#include <sys/socket.h>
*/
import "C"

import (
	"net"
	"unsafe"

	"tailscale.com/net/netmon"
)

func interfaces() ([]netmon.Interface, error) {
	var list *C.struct_ifaddrs
	if rc, err := C.getifaddrs(&list); rc != 0 {
		return nil, err
	}
	defer C.freeifaddrs(list)

	var out []netmon.Interface
	at := map[string]int{}
	for entry := list; entry != nil; entry = entry.ifa_next {
		name := C.GoString(entry.ifa_name)
		i, seen := at[name]
		if !seen {
			i = len(out)
			at[name] = i
			out = append(out, netmon.Interface{
				Interface: &net.Interface{
					Index: int(C.if_nametoindex(entry.ifa_name)),
					MTU:   1500, // it isn't told here, and Tailscale uses its own
					Name:  name,
					Flags: flags(uint(entry.ifa_flags)),
				},
				AltAddrs: []net.Addr{}, // not nil, which would ask net.Interfaces' way
			})
		}
		if ip := address(entry.ifa_addr); ip != nil {
			mask := net.IPMask(address(entry.ifa_netmask))
			if len(mask) != len(ip) {
				mask = net.CIDRMask(8*len(ip), 8*len(ip))
			}
			out[i].AltAddrs = append(out[i].AltAddrs, &net.IPNet{IP: ip, Mask: mask})
		}
	}
	return out, nil
}

// address is 4 or 16 bytes, or nil for one that isn't an IP address.
func address(sa *C.struct_sockaddr) net.IP {
	if sa == nil {
		return nil
	}
	switch sa.sa_family {
	case C.AF_INET:
		in := (*C.struct_sockaddr_in)(unsafe.Pointer(sa))
		return C.GoBytes(unsafe.Pointer(&in.sin_addr), 4)
	case C.AF_INET6:
		in := (*C.struct_sockaddr_in6)(unsafe.Pointer(sa))
		return C.GoBytes(unsafe.Pointer(&in.sin6_addr), 16)
	}
	return nil
}

func flags(from uint) (f net.Flags) {
	for _, m := range []struct {
		bit  uint
		flag net.Flags
	}{
		{C.IFF_UP, net.FlagUp},
		{C.IFF_RUNNING, net.FlagRunning},
		{C.IFF_LOOPBACK, net.FlagLoopback},
		{C.IFF_POINTOPOINT, net.FlagPointToPoint},
		{C.IFF_BROADCAST, net.FlagBroadcast},
		{C.IFF_MULTICAST, net.FlagMulticast},
	} {
		if from&m.bit != 0 {
			f |= m.flag
		}
	}
	return f
}
