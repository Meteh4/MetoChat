#!/usr/bin/env python3
"""Owner-run synthetic two-peer bridge. No credentials, persistence or production use."""
import select
import socket

with socket.socket() as listener:
    listener.bind(('127.0.0.1', 43827))
    listener.listen(2)
    listener.settimeout(120)
    print('Relay listening on 127.0.0.1:43827', flush=True)
    first, _ = listener.accept()
    print('First peer connected', flush=True)
    try:
        second, _ = listener.accept()
    except BaseException:
        first.close()
        raise
    print('Second peer connected', flush=True)
    with first, second:
        sockets = (first, second)
        while True:
            ready, _, _ = select.select(sockets, [], [], 90)
            if not ready:
                raise TimeoutError('relay idle for 90 seconds')
            for source in ready:
                data = source.recv(65536)
                if not data:
                    print('Peer disconnected; relay stopped', flush=True)
                    raise SystemExit(0)
                (second if source is first else first).sendall(data)
