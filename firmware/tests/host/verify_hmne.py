"""Live, read-only HNN8 fixture checks. Use only with the Horizon serial coprocessor."""
import argparse
import hashlib
from pathlib import Path
import random
import struct
import sys
import time
import zlib

import serial

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--port', required=True)
parser.add_argument('--hmne', type=Path, required=True, help='Local HMNE directory containing the reviewed esp32_probe.py')
args = parser.parse_args()
sys.path.insert(0, str(args.hmne.resolve()))
from esp32_probe import encode_frame, decode_frame

grid = (args.hmne / 'acc_grid_seed1.bin').read_bytes()
if hashlib.sha256(grid).hexdigest() != 'f2728c0f7e69dbc3060c4627b23ba990dd9942b0be6f6cd23075bb68942c5f5e':
    raise ValueError('Unexpected reference grid')
port = serial.Serial(port=None, baudrate=115200, timeout=0.15, write_timeout=1)
port.dtr = port.rts = False
port.port = args.port


def receive(deadline):
    while time.monotonic() < deadline:
        packet = port.read_until(b'\x00', 143)
        if packet.endswith(b'\x00'):
            frame = decode_frame(packet[:-1])
            if frame:
                return frame
    raise TimeoutError('No valid frame before deadline')


def request(kind, seq, payload, expected):
    port.write(encode_frame(kind, seq, payload))
    deadline = time.monotonic() + 2.5
    while True:
        reply = receive(deadline)
        if reply.sequence == seq and reply.type != 3:
            if reply.type != expected:
                raise RuntimeError(f'unexpected response {reply.type} at {seq}')
            return reply.payload


with port:
    time.sleep(1.0)
    port.reset_input_buffer()
    port.write(b'\0')
    caps = request(1, 100, b'', 2)
    if len(caps) != 17 or caps[:3] != bytes([1, 1, 2]) or caps[15] != 128:
        raise RuntimeError('Expected v1 serial / firmware 1.2')
    print('HELLO OK firmware 1.2, AP started', bool(caps[10]), flush=True)
    if request(4, 101, b'horizon', 5) != b'horizon':
        raise RuntimeError('echo mismatch')
    status = request(6, 102, b'HNN8', 7)
    if status != b'HNN8\x01' + struct.pack('<I', zlib.crc32(grid)):
        raise RuntimeError('on-device grid CRC mismatch')
    print('on-board CRC32 of all 65,536 logits matches host grid', hex(zlib.crc32(grid)), flush=True)
    if request(6, 103, b'HNN8\x00', 9) != b'\x02':
        raise RuntimeError('bad length was not rejected')
    rng = random.Random(13)
    cases = [(0, 0), (0, 127), (127, 0), (127, 127), (-128, -128), (127, -128), (-128, 127)]
    cases += [(rng.randrange(-128, 128), rng.randrange(-128, 128)) for _ in range(128)]
    for n, (x, y) in enumerate(cases):
        query = b'HNN8' + struct.pack('bb', x, y)
        reply = request(6, 104 + n, query, 7)
        logit, = struct.unpack_from('<i', grid, 4 * (256 * (y + 128) + x + 128))
        if reply != query + struct.pack('<iB', logit, int(logit >= 0)):
            raise RuntimeError(f'wrong result for {x}, {y}')
        if n < 4:
            print('XOR', x // 127, y // 127, '=>', reply[-1], 'logit', logit)
    print(len(cases), 'individual logits and decisions verified', flush=True)
    deadline = time.monotonic() + 12
    while True:
        hb = receive(deadline)
        if hb.type == 3 and len(hb.payload) == 13:
            print('Heartbeat uptime_ms, stations, free_heap, min_heap', struct.unpack('<IBII', hb.payload))
            break
    if not caps[10]:
        raise RuntimeError('SoftAP is off')
print('PASS, port closed')
