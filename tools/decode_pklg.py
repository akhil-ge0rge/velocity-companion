#!/usr/bin/env python3
"""
Decode an Apple PacketLogger (.pklg) Bluetooth trace into a timeline of BLE ATT traffic.

Shows every write the phone sent to the watch and every notification/read the watch sent
back, with characteristic names where the handle is known. Used to work out the Cult
Velocity's private protocol from a trace of the official app.

Usage:
    python3 tools/decode_pklg.py trace.pklg [--handles handles.txt] [--all]

--handles  Text file of lines like "handle=0x0012 <service-uuid> <char-uuid> [...]"
           (the app logs these under the logcat tag WatchRaw). Handles found in the trace's
           own service discovery are used too.
--all      Also show traffic for Generic Access/Attribute, HID and firmware-update handles.
"""

import argparse
import re
import struct
import sys
from collections import defaultdict
from datetime import datetime

# PacketLogger record types
HCI_COMMAND, HCI_EVENT, ACL_SENT, ACL_RECV = 0x00, 0x01, 0x02, 0x03

ATT_CID = 0x0004
ATT_OPS = {
    0x01: "error", 0x02: "mtu-req", 0x03: "mtu-rsp",
    0x08: "read-by-type-req", 0x09: "read-by-type-rsp",
    0x0A: "read-req", 0x0B: "read-rsp", 0x0C: "read-blob-req", 0x0D: "read-blob-rsp",
    0x10: "read-by-group-req", 0x11: "read-by-group-rsp",
    0x12: "write-req", 0x13: "write-rsp", 0x52: "write-cmd",
    0x16: "prep-write-req", 0x18: "exec-write-req",
    0x1B: "notify", 0x1D: "indicate", 0x1E: "confirm",
}

SIG_BASE = "-0000-1000-8000-00805f9b34fb"
NAMES = {
    "2a00": "device-name", "2a19": "battery", "2a37": "heart-rate",
    "ff02": "CMD", "ff03": "RESP", "ff04": "ff04",
    "fea1": "pedometer", "fec9": "fec9", "2902": "cccd",
}
# Services whose traffic is noise for protocol work (GAP, GATT, HID, Realtek OTA).
NOISY_SERVICES = ("1800", "1801", "1812", "6287")


def short(uuid: str) -> str:
    return uuid[4:8]


def uuid_from_le(b: bytes) -> str:
    if len(b) == 2:
        return f"0000{b[1]:02x}{b[0]:02x}{SIG_BASE}"
    h = b[::-1].hex()
    return f"{h[0:8]}-{h[8:12]}-{h[12:16]}-{h[16:20]}-{h[20:32]}"


class HandleMap:
    def __init__(self):
        self.chars = {}  # value handle -> (service uuid, char uuid)
        self.services = []  # (start, end, uuid)

    def load_file(self, path):
        pat = re.compile(r"handle=0x([0-9a-fA-F]+)\s+(\S+)\s+(\S+)")
        with open(path) as f:
            for line in f:
                m = pat.search(line)
                if m:
                    self.chars[int(m[1], 16)] = (m[2].lower(), m[3].lower())

    def service_for(self, handle):
        for start, end, uuid in self.services:
            if start <= handle <= end:
                return uuid
        return None

    def name(self, handle):
        if handle in self.chars:
            svc, ch = self.chars[handle]
            return f"{short(svc)}/{NAMES.get(short(ch), short(ch))}"
        if handle - 1 in self.chars:  # CCCD usually sits right after the value handle
            svc, ch = self.chars[handle - 1]
            return f"{short(svc)}/{NAMES.get(short(ch), short(ch))}.cccd"
        svc = self.service_for(handle)
        return f"{short(svc)}/h{handle:04x}" if svc else f"h{handle:04x}"

    def is_noisy(self, handle):
        svc = None
        if handle in self.chars:
            svc = self.chars[handle][0]
        elif handle - 1 in self.chars:
            svc = self.chars[handle - 1][0]
        else:
            svc = self.service_for(handle)
        return svc is not None and short(svc) in NOISY_SERVICES


def read_records(data: bytes):
    """Yields (timestamp, type, payload). Handles big- and little-endian length fields."""
    if len(data) < 4:
        return
    be_len = struct.unpack(">I", data[:4])[0]
    endian = ">" if 9 <= be_len < 65536 else "<"
    off = 0
    while off + 13 <= len(data):
        (length,) = struct.unpack(endian + "I", data[off:off + 4])
        if length < 9 or off + 4 + length > len(data):
            break
        secs, usecs = struct.unpack(endian + "II", data[off + 4:off + 12])
        if endian == "<":  # little-endian files store usecs first
            usecs, secs = secs, usecs
        rtype = data[off + 12]
        payload = data[off + 13:off + 4 + length]
        yield secs + usecs / 1e6, rtype, payload
        off += 4 + length


def att_packets(records):
    """Reassembles ACL fragments into L2CAP frames and yields ATT PDUs."""
    pending = {}  # (direction, conn handle) -> [expected len, bytearray, ts]
    for ts, rtype, p in records:
        if rtype not in (ACL_SENT, ACL_RECV) or len(p) < 4:
            continue
        direction = "tx" if rtype == ACL_SENT else "rx"
        hdr, acl_len = struct.unpack("<HH", p[:4])
        conn, pb = hdr & 0x0FFF, (hdr >> 12) & 0x3
        body = p[4:4 + acl_len]
        key = (direction, conn)
        if pb in (0x0, 0x2):  # start of an L2CAP frame
            if len(body) < 4:
                continue
            l2_len = struct.unpack("<H", body[:2])[0]
            pending[key] = [l2_len + 4, bytearray(body), ts]
        elif pb == 0x1 and key in pending:  # continuation
            pending[key][1] += body
        else:
            continue
        need, buf, start_ts = pending[key]
        if len(buf) >= need:
            del pending[key]
            l2_len, cid = struct.unpack("<HH", buf[:4])
            if cid == ATT_CID:
                yield start_ts, direction, conn, bytes(buf[4:4 + l2_len])


def learn_discovery(pdu, last_req, hmap):
    """Fills the handle map from service/characteristic discovery responses in the trace."""
    op = pdu[0]
    if op == 0x11 and len(pdu) > 2:  # read by group type response (primary services)
        n = pdu[1]
        for i in range(2, len(pdu) - n + 1, n):
            start, end = struct.unpack("<HH", pdu[i:i + 4])
            hmap.services.append((start, end, uuid_from_le(pdu[i + 4:i + n])))
    elif op == 0x09 and len(pdu) > 2 and last_req == "chars":  # characteristic declarations
        n = pdu[1]
        for i in range(2, len(pdu) - n + 1, n):
            value_handle = struct.unpack("<H", pdu[i + 3:i + 5])[0]
            uuid = uuid_from_le(pdu[i + 5:i + n])
            svc = hmap.service_for(value_handle) or "????????" + SIG_BASE
            hmap.chars.setdefault(value_handle, (svc, uuid))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("trace")
    ap.add_argument("--handles")
    ap.add_argument("--all", action="store_true")
    args = ap.parse_args()

    with open(args.trace, "rb") as f:
        data = f.read()

    hmap = HandleMap()
    if args.handles:
        hmap.load_file(args.handles)

    pdus = list(att_packets(read_records(data)))

    # Pass 1: learn handles from any discovery in the trace.
    last_req = None
    for _, direction, _, pdu in pdus:
        if direction == "tx" and pdu[0] == 0x08 and len(pdu) >= 7:
            last_req = "chars" if pdu[5:7] == b"\x03\x28" else None
        if direction == "rx":
            learn_discovery(pdu, last_req, hmap)

    # Pass 2: print the timeline.
    counts = defaultdict(int)
    pending_read = {}
    for ts, direction, conn, pdu in pdus:
        op = pdu[0]
        name = ATT_OPS.get(op, f"op{op:02x}")
        t = datetime.fromtimestamp(ts).strftime("%H:%M:%S.%f")[:-3]

        if op in (0x12, 0x52, 0x1B, 0x1D, 0x0A) and len(pdu) >= 3:
            handle = struct.unpack("<H", pdu[1:3])[0]
            if op == 0x0A:
                pending_read[conn] = handle
                continue
            if not args.all and hmap.is_noisy(handle):
                continue
            arrow = "phone->watch" if direction == "tx" else "watch->phone"
            value = pdu[3:]
            counts[hmap.name(handle)] += 1
            print(f"{t}  {arrow}  {name:<9} {hmap.name(handle):<18} {len(value):>3}B  {value.hex(' ').upper()}")
        elif op == 0x0B and conn in pending_read:
            handle = pending_read.pop(conn)
            if not args.all and hmap.is_noisy(handle):
                continue
            counts[hmap.name(handle)] += 1
            print(f"{t}  watch->phone  read-rsp  {hmap.name(handle):<18} {len(pdu) - 1:>3}B  {pdu[1:].hex(' ').upper()}")
        elif op == 0x01 and len(pdu) >= 5:
            req, handle, err = pdu[1], struct.unpack("<H", pdu[2:4])[0], pdu[4]
            print(f"{t}  watch->phone  error     {hmap.name(handle):<18} req=0x{req:02x} err=0x{err:02x}")

    print(f"\n{len(pdus)} ATT packets. By characteristic:", file=sys.stderr)
    for k, v in sorted(counts.items(), key=lambda kv: -kv[1]):
        print(f"  {k:<20} {v}", file=sys.stderr)
    if not hmap.chars:
        print("\nNo handle names: pass --handles, or reconnect the watch to Watch Manager to log them.",
              file=sys.stderr)


if __name__ == "__main__":
    main()
