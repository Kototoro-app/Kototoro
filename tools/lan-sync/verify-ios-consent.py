"""Exercise actual iOS/Kotlin approval outcomes using disposable fixture keys and secrets."""
import importlib.util
from pathlib import Path
import json
import os
import re
import subprocess
import sys

spec = importlib.util.spec_from_file_location("fixture", Path(__file__).with_name("smoke-jpake-consent.py"))
mod = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mod)
sim, swift, mac = sys.argv[1:4]
local_pin = "a" * 64
if len(sys.argv) == 6:
    p12, local_pin = sys.argv[4:]
    assert re.fullmatch(r"[a-f0-9]{64}", local_pin)
    os.environ["SIMCTL_CHILD_LAN_TRUST_FIXTURE_P12"] = p12
else:
    assert len(sys.argv) == 4
id = "a" * 32
for method, secret in [("CODE", "000123"), ("QR", "b" * 32)]:
    for case in ("grant", "wrong", "declined"):
        with mod.peer([mac, "prefaced-responder"]) as peer:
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
                    assert identity == {"name": "iOS fixture", "certificateSha256": local_pin}
                    mod.send(peer, 1, json.dumps({"name": "Mac fixture", "certificateSha256": "b" * 64}).encode())
                    assert mod.receive(peer, 2) == bytes([1])
                    mod.send(peer, 2, bytes([0 if case == "declined" else 1]))
                stdout, _ = runner.communicate(timeout=20)
                assert runner.returncode == 0, (case, stdout, runner.returncode)
                assert (b"PASS no grant" if case != "grant" else b"PASS grant") in stdout
                if len(sys.argv) == 6 and case == "grant":
                    assert b"PASS grant reopen, revoke" in stdout
                print(method, case, "PASS")
            finally:
                if runner.poll() is None:
                    runner.kill()
                    runner.wait()


for method in ("CODE", "QR"):
    for case in ("grant", "wrong", "declined", "stale"):
        listener = subprocess.Popen(["xcrun", "simctl", "spawn", sim, swift, "respond",
                                     "grant" if case == "grant" else "none"], stdout=subprocess.PIPE)
        try:
            invitation = re.fullmatch(rb"PORT ([0-9]+) ([a-f0-9]{32}) ([0-9]{6}) kototoro-lan:v1:([a-f0-9]{32}):([a-f0-9]{32})\n",
                                      listener.stdout.readline())
            assert invitation and invitation[2] == invitation[4]
            invite_id = invitation[2].decode()
            supplied = invitation[3 if method == "CODE" else 5].decode()
            if case == "wrong":
                supplied = supplied[:-1] + ("0" if supplied[-1] != "0" else "1")
            if case == "stale":
                invite_id = invite_id[:-1] + ("0" if invite_id[-1] != "0" else "1")
            with mod.peer([mac, "prefaced-initiator", invitation[1].decode()]) as host:
                # The native fixture consumes this text via private stdin only.
                secret = f"kototoro-lan/pair/v1:{invite_id}:{method}:{supplied}".encode()
                host.stdin.write(bytes([len(secret)]) + secret)
                host.stdin.flush()
                auth = host.stdout.readline()
                if case in ("wrong", "stale"):
                    assert not auth
                else:
                    assert auth == b"AUTH\n"
                    mod.send(host, 1, json.dumps({"name": "Mac fixture", "certificateSha256": "b" * 64}).encode())
                    assert json.loads(mod.receive(host, 1)) == {"name": "iOS fixture", "certificateSha256": local_pin}
                    mod.send(host, 2, bytes([0 if case == "declined" else 1]))
                    assert mod.receive(host, 2) == bytes([0 if case == "declined" else 1])
            stdout, _ = listener.communicate(timeout=20)
            assert listener.returncode == 0, (case, stdout, listener.returncode)
            assert (b"PASS grant" if case == "grant" else b"PASS no grant") in stdout
            if len(sys.argv) == 6 and case == "grant":
                assert b"PASS grant reopen, revoke" in stdout
            print("iOS responder", method, case, "PASS")
        finally:
            if listener.poll() is None:
                listener.kill()
                listener.wait()
