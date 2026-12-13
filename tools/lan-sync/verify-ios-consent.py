"""Exercise actual iOS/Kotlin approval outcomes using disposable fixture keys and secrets."""
import importlib.util
from pathlib import Path
import json
import re
import subprocess
import sys

spec = importlib.util.spec_from_file_location("fixture", Path(__file__).with_name("smoke-jpake-consent.py"))
mod = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mod)
sim, swift, mac = sys.argv[1:]
id = "a" * 32
for method, secret in [("CODE", "000123"), ("QR", "b" * 32)]:
    for case in ("grant", "wrong", "declined"):
        with mod.peer([mac, "responder"]) as peer:
            match = re.fullmatch(rb"PORT ([0-9]+)\n", peer.stdout.readline())
            assert match
            mac_port = match[1].decode()
            mod.credential(peer, method, secret)
            supplied = secret[:-1] + "2" if case == "wrong" else secret
            runner = subprocess.Popen(["xcrun", "simctl", "spawn", sim, swift, mac_port, method,
                                       "grant" if case == "grant" else "none"],
                                      stdin=subprocess.PIPE, stdout=subprocess.PIPE)
            try:
                runner.stdin.write(supplied.encode("ascii"))
                runner.stdin.close()
                runner.stdin = None
                auth = peer.stdout.readline()
                if case == "wrong":
                    assert not auth
                else:
                    assert auth == b"AUTH\n"
                    identity = json.loads(mod.receive(peer, 1))
                    assert identity == {"name": "iOS fixture", "certificateSha256": "a" * 64}
                    mod.send(peer, 1, json.dumps({"name": "Mac fixture", "certificateSha256": "b" * 64}).encode())
                    assert mod.receive(peer, 2) == bytes([1])
                    mod.send(peer, 2, bytes([0 if case == "declined" else 1]))
                stdout, _ = runner.communicate(timeout=20)
                assert runner.returncode == 0, (case, stdout, runner.returncode)
                assert (b"PASS no grant" if case != "grant" else b"PASS grant") in stdout
                print(method, case, "PASS")
            finally:
                if runner.poll() is None:
                    runner.kill()
                    runner.wait()
