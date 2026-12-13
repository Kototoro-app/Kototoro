"""Exercise the loopback J-PAKE fixture via stdio on Linux or a test Android emulator."""
import argparse
import re
import struct
import subprocess
import tempfile
import uuid
from pathlib import Path
from contextlib import contextmanager, ExitStack


@contextmanager
def peer(command):
    child = subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    try:
        yield child
    finally:
        child.stdin.close()
        try:
            child.wait(timeout=10)
        except subprocess.TimeoutExpired:
            child.kill()
            child.wait()
        child.stdout.close()


def credential(child, method, secret):
    label = f"kototoro-lan/pair/v1:{'a' * 32}:{method}:{secret}".encode("ascii")
    child.stdin.write(bytes([len(label)]) + label)
    child.stdin.flush()


def send(child, kind, payload):
    child.stdin.write(b"S" + bytes([kind]) + struct.pack(">H", len(payload)) + payload)
    child.stdin.flush()
    assert child.stdout.read(1) == b"Y"


def receive(child, kind):
    child.stdin.write(b"R" + bytes([kind]))
    child.stdin.flush()
    size, = struct.unpack(">H", child.stdout.read(2))
    assert 0 < size <= 1024
    return child.stdout.read(size)


def check(exe, method, expected, given, success, *, client_exe=None):
    with ExitStack() as stack:
        listener = stack.enter_context(peer(exe + ["responder"]))
        status = listener.stdout.readline()
        match = re.fullmatch(rb"PORT ([0-9]+)\r?\n", status)
        assert match, f"No fixture listener port: {status!r}"
        client = stack.enter_context(peer((client_exe or exe) + ["initiator", match[1].decode("ascii")]))
        credential(listener, method, expected)
        credential(client, method, given)
        if not success:
            assert listener.stdout.readline() == client.stdout.readline() == b""
            assert listener.wait(timeout=8) != 0 and client.wait(timeout=8) != 0
            return
        assert listener.stdout.readline().rstrip(b"\r\n") == client.stdout.readline().rstrip(b"\r\n") == b"AUTH"
        for outgoing, incoming, identity in [(client, listener, b"test phone"), (listener, client, b"test TV")]:
            send(outgoing, 1, identity)
            assert receive(incoming, 1) == identity
            send(outgoing, 2, b"\x01")
            assert receive(incoming, 2) == b"\x01"


def check_adb(serial, fixture, method, expected, given, success):
    adb = ["adb", "-s", serial]
    remote = "/data/local/tmp/kototoro-fixture-" + uuid.uuid4().hex

    def send_frame(kind, payload):
        return b"S" + bytes([kind]) + struct.pack(">H", len(payload)) + payload

    def send_secret(secret):
        label = f"kototoro-lan/pair/v1:{'a' * 32}:{method}:{secret}".encode("ascii")
        return bytes([len(label)]) + label

    client_identity, server_identity = b"test phone", b"test TV"
    yes = bytes([1])
    with tempfile.TemporaryDirectory(prefix="kototoro-jpake-") as local:
        local = Path(local)
        (local / "client.in").write_bytes(send_secret(given) + send_frame(1, client_identity) +
                                         b"R" + bytes([1]) + send_frame(2, yes) + b"R" + bytes([2]))
        (local / "server.in").write_bytes(send_secret(expected) + b"R" + bytes([1]) +
                                         send_frame(1, server_identity) + b"R" + bytes([2]) + send_frame(2, yes))
        subprocess.run(adb + ["shell", "mkdir", remote], check=True, capture_output=True)
        try:
            for name in ("server.in", "client.in"):
                subprocess.run(adb + ["push", str(local / name), f"{remote}/{name}"], check=True, capture_output=True)
            # Files avoid Windows adb's treatment of redirected binary stdin.
            run = (
                f"cd {remote} || exit 90; "
                f"{fixture} responder <server.in >server.out & pid=$!; "
                "i=0; while ! grep -q '^PORT ' server.out; do "
                "i=$((i+1)); if [ $i -ge 30 ]; then kill $pid; exit 91; fi; sleep 0.2; done; "
                'read _ port <server.out; '
                f'{fixture} initiator "$port" <client.in >client.out; client=$?; '
                'wait $pid; server=$?; echo "fixture-exit $client $server"'
            )
            result = subprocess.run(adb + ["shell", run], check=True, capture_output=True, timeout=25)
            want = b"fixture-exit 0 0" if success else b"fixture-exit 1 1"
            assert want in result.stdout, result.stdout
            for name in ("server.out", "client.out"):
                subprocess.run(adb + ["pull", f"{remote}/{name}", str(local / name)], check=True, capture_output=True)
            server = (local / "server.out").read_bytes().split(b"\n", 1)[1]
            client = (local / "client.out").read_bytes()
            if success:
                assert server == b"AUTH\n" + struct.pack(">H", len(client_identity)) + client_identity + b"Y" + bytes([0, 1, 1]) + b"Y"
                assert client == b"AUTH\nY" + struct.pack(">H", len(server_identity)) + server_identity + b"Y" + bytes([0, 1, 1])
            else:
                assert not server and not client
        finally:
            subprocess.run(adb + ["shell", "rm", "-f", *(f"{remote}/{name}" for name in
                           ("server.in", "client.in", "server.out", "client.out"))], capture_output=True)
            subprocess.run(adb + ["shell", "rmdir", remote], capture_output=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("fixture", help="Local or emulator path to the built fixture")
    parser.add_argument("--adb", help="Run in this test Android emulator (ADB serial)")
    parser.add_argument("--simulator", help="Test iOS simulator UUID, already booted")
    parser.add_argument("--host-fixture", help="Test fixture binary built for the Mac host")
    parser.add_argument("--client-fixture", help="Also test both roles with a second local fixture")
    args = parser.parse_args()
    if args.client_fixture and (args.adb or args.simulator):
        parser.error("--client-fixture requires local loopback mode")
    if args.simulator and (args.adb or not args.host_fixture or
                           not re.fullmatch(r"[a-fA-F0-9-]{36}", args.simulator)):
        parser.error("Expected a test simulator UUID and host fixture")
    if args.adb and not re.fullmatch(r"emulator-[0-9]+", args.adb):
        parser.error("Expected a test emulator serial")
    if args.adb and not re.fullmatch(r"/data/local/tmp/[A-Za-z0-9._-]+", args.fixture):
        parser.error("Expected an exact test executable in /data/local/tmp")
    for method, secret in [("CODE", "000123"), ("QR", "b" * 32)]:
        for given, expected in ((secret, True), (secret[:-1] + "2", False)):
            if args.adb:
                check_adb(args.adb, args.fixture, method, secret, given, expected)
            elif args.simulator:
                simulator = ["xcrun", "simctl", "spawn", args.simulator, args.fixture]
                host = [args.host_fixture]
                check(simulator, method, secret, given, expected, client_exe=host)
                check(host, method, secret, given, expected, client_exe=simulator)
            elif args.client_fixture:
                check([args.fixture], method, secret, given, expected, client_exe=[args.client_fixture])
                check([args.client_fixture], method, secret, given, expected, client_exe=[args.fixture])
            else:
                check([args.fixture], method, secret, given, expected)
        print(f"{method}: correct secret exchanged fixture frames; wrong secret rejected")
