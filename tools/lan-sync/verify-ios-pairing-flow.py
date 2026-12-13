"""Validate the actual foreground coordinator against a separate loopback PAKE peer."""
import importlib.util
import json
from pathlib import Path
import re
import subprocess
import sys

spec = importlib.util.spec_from_file_location("fixture", Path(__file__).with_name("smoke-jpake-consent.py"))
mod = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mod)

sim, swift, mac, p12 = sys.argv[1:]
for method, secret in [("CODE", "000123"), ("QR", "b" * 32)]:
    for case in ["grant", "declined", "wrong", "cancel"]:
        with mod.peer([mac, "prefaced-responder"]) as peer:
            port = re.fullmatch(rb"PORT ([0-9]+)\n", peer.stdout.readline())[1].decode()
            mod.credential(peer, method, secret)
            supplied = secret[:-1] + "2" if case == "wrong" else secret
            client = subprocess.Popen(["xcrun", "simctl", "spawn", sim, swift, port, method, case, p12],
                                      stdin=subprocess.PIPE, stdout=subprocess.PIPE)
            try:
                client.stdin.write(supplied.encode("ascii"))
                client.stdin.close()
                client.stdin = None
                authorized = peer.stdout.readline()
                if case == "wrong":
                    assert not authorized
                else:
                    assert authorized == b"AUTH\n"
                    user = json.loads(mod.receive(peer, 1))
                    assert user["name"] == "iOS flow fixture"
                    mod.send(peer, 1, json.dumps({"name": "Mac fixture", "certificateSha256": "b" * 64}).encode())
                    if case != "cancel":
                        assert mod.receive(peer, 2) == bytes([case == "grant"])
                        mod.send(peer, 2, bytes([case == "grant"]))
                stdout, _ = client.communicate(timeout=12)
                assert client.returncode == 0 and b"PASS " in stdout, (method, case, stdout)
                print(method, case, stdout.decode().strip())
            finally:
                if client.poll() is None:
                    client.kill()
                    client.wait()
