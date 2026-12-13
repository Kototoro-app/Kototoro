"""Linux loopback spike; requires the Mbed TLS 3.6.8 demo executables, never used by the app."""
import pathlib
import socket
import sys
import subprocess
import threading
import time

if len(sys.argv) != 3:
    raise SystemExit('usage: verify-jpake.py SSL_PROGRAM_DIRECTORY TEST_OUTPUT_DIRECTORY')
BIN = pathlib.Path(sys.argv[1]).resolve()
ROOT = pathlib.Path(sys.argv[2]).resolve()
ROOT.mkdir(parents=True, exist_ok=True)
SUITE = 'TLS-ECJPAKE-WITH-AES-128-CCM-8'
OPTIONS = ['server_addr=127.0.0.1', 'min_version=tls12', 'max_version=tls12',
           'force_ciphersuite=' + SUITE, 'tickets=0']
CODE = '271828'
QR = '0'*16 + '1'*16
assert (BIN / 'ssl_server2').exists()

def listener():
    sock = socket.socket()
    sock.bind(('127.0.0.1', 0))
    sock.listen(1)
    sock.settimeout(5)
    return sock

def start_local_server(password, label):
    with listener() as reservation:
        port = reservation.getsockname()[1]
    log = ROOT / (label + '.server.log')
    with log.open('w') as f:
        child = subprocess.Popen(['stdbuf', '-oL', str(BIN / 'ssl_server2'), *OPTIONS,
                                  'server_port=' + str(port), 'ecjpake_pw=' + password,
                                  'cache_max=0'], stdout=f, stderr=subprocess.STDOUT)
    deadline = time.monotonic() + 5
    while 'Bind on' not in log.read_text(errors='replace'):
        if child.poll() is not None or time.monotonic() >= deadline:
            child.terminate()
            child.wait(timeout=3)
            raise RuntimeError('fixture server did not start')
        time.sleep(.035)
    return child, port, log

def check(server_pass, client_pass, label, accepted):
    server, backend_port, _ = start_local_server(server_pass, label)
    captured = [bytearray(), bytearray()]
    relay_errors = []
    try:
        with listener() as proxy:
            def forwarding():
                try:
                    client, _ = proxy.accept()
                    with client, socket.create_connection(('127.0.0.1', backend_port), 3) as backend:
                        client.settimeout(5)
                        backend.settimeout(5)
                        def pump(src, dst, index):
                            try:
                                while (data := src.recv(65536)):
                                    captured[index].extend(data)
                                    dst.sendall(data)
                            except (OSError, TimeoutError):
                                pass
                            finally:
                                try:
                                    dst.shutdown(socket.SHUT_WR)
                                except OSError:
                                    pass
                        upstream = threading.Thread(target=pump, args=(client, backend, 0))
                        upstream.start()
                        pump(backend, client, 1)
                        upstream.join(timeout=6)
                except OSError as e:
                    relay_errors.append(str(e))
            proxy_thread = threading.Thread(target=forwarding)
            proxy_thread.start()
            proc = subprocess.run([str(BIN / 'ssl_client2'), *OPTIONS,
                                   'server_port=' + str(proxy.getsockname()[1]),
                                   'ecjpake_pw=' + client_pass], capture_output=True, text=True, timeout=8)
            proxy_thread.join(timeout=8)
            assert not proxy_thread.is_alive() and not relay_errors
        body = proc.stdout + proc.stderr
        received_http = 'HTTP/1.0 200 OK' in body or 'HTTP/1.1 200 OK' in body
        assert received_http == accepted, (label, proc.returncode, body[-850:])
        assert len(captured[0]) and len(captured[1]), label
        wire = b''.join(captured)
        assert all(x.encode() not in wire for x in (server_pass, client_pass)), label
        assert b'GET /' not in wire and b'HTTP/1.0 200 OK' not in wire, label
        print(label, 'encrypted application response verified' if accepted else 'rejected before app data')
        return bytes(captured[0])
    finally:
        if server.poll() is None: server.terminate()
        server.wait(timeout=3)

def replay(data):
    server, port, log = start_local_server(CODE, 'recording-replay')
    try:
        with socket.create_connection(('127.0.0.1', port), 2) as conn:
            conn.settimeout(2)
            conn.sendall(data)
            conn.shutdown(socket.SHUT_WR)
            try:
                while conn.recv(4096): pass
            except (OSError, TimeoutError):
                pass
        end = time.monotonic() + 2
        while 'failed' not in log.read_text(errors='replace').lower() and time.monotonic() < end:
            time.sleep(.05)
        contents = log.read_text(errors='replace')
        assert 'failed' in contents.lower()
        assert 'HTTP/1.0 200 OK' not in contents and 'Write to client' not in contents
        print('recording-replay rejected before app data')
    finally:
        if server.poll() is None: server.terminate()
        server.wait(timeout=3)

recording = check(CODE, CODE, 'matching-code', True)
check(CODE, '271829', 'wrong-code', False)
check(QR, QR, 'matching-qr-secret', True)
replay(recording)
