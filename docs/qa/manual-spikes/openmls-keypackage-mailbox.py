#!/usr/bin/env python3
"""Synthetic single-use KeyPackage mailbox and bridge; NOT a production service.

On localhost only. The first connection must be the synthetic Bob publisher and
its first length-prefixed frame is stored in memory. The second connection is the
synthetic Alice claimant. After one claim, the mailbox is empty and the program
only forwards traffic for this one session. It has no identity authentication,
persistence, retry or delivery guarantees. Never use real credentials or data.
"""
import select
import socket
import struct

LIMIT = 1024 * 1024


def read_exact(sock, size):
    chunks = bytearray()
    while len(chunks) < size:
        part = sock.recv(size - len(chunks))
        if not part:
            raise ConnectionError('publisher disconnected before publishing')
        chunks.extend(part)
    return bytes(chunks)


with socket.socket() as listener:
    listener.bind(('127.0.0.1', 43827))
    listener.listen(2)
    listener.settimeout(120)
    print('Mailbox listening on 127.0.0.1:43827; connect Bob first', flush=True)
    publisher, _ = listener.accept()
    with publisher:
        publisher.settimeout(90)
        header = read_exact(publisher, 4)
        length = struct.unpack('!I', header)[0]
        if length == 0 or length > LIMIT:
            raise ValueError('invalid KeyPackage frame length')
        package = read_exact(publisher, length)
        print('Synthetic KeyPackage published (in memory)', flush=True)
        claimant, _ = listener.accept()
        with claimant:
            claimant.settimeout(90)
            frame = header + package
            package = None  # one claim in this process; never persist the package
            claimant.sendall(frame)
            frame = None
            print('Synthetic KeyPackage claimed once', flush=True)
            publisher.settimeout(None)
            claimant.settimeout(None)
            sockets = (publisher, claimant)
            while True:
                ready, _, _ = select.select(sockets, [], [], 90)
                if not ready:
                    raise TimeoutError('bridge idle for 90 seconds')
                for source in ready:
                    data = source.recv(65536)
                    if not data:
                        print('Peer disconnected; mailbox stopped', flush=True)
                        raise SystemExit(0)
                    (claimant if source is publisher else publisher).sendall(data)
