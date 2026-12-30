#!/usr/bin/env python3
"""A pretend 3DS for the scenes wifi and wifiHomebrew, for this computer alone (127.0.0.1), read only.

    python3 -m venv v && v/bin/pip install impacket pyftpdlib
    v/bin/python3 tools/pretend_3ds.py FRAMES_DIR/card      (stop it with Ctrl+C)

4450: microSD Management (SMB 1, share microSD). 4451: ftpd, open to all. 4452: ftpd with a login. The login is player, sesame.
"""
import os
import sys
import threading

from impacket import ntlm, smb, smbserver
from pyftpdlib.authorizers import DummyAuthorizer
from pyftpdlib.handlers import FTPHandler
from pyftpdlib.ioloop import IOLoop
from pyftpdlib.servers import FTPServer

card = os.path.abspath(sys.argv[1])
os.makedirs(os.path.join(card, "DCIM"), exist_ok=True)

console = smbserver.SimpleSMBServer(listenAddress="127.0.0.1", listenPort=4450)
console.addShare("microSD", card, "", readOnly="yes")
console.setSMB2Support(False)
console.addCredential("player", 0, ntlm.compute_lmhash("sesame"), ntlm.compute_nthash("sesame"))
console.setLogFile(os.devnull)


def find_close(conn, server, command, packet):
    """impacket has no answer to this one; the app asks it after each folder."""
    answer = smb.SMBCommand(0x34)
    answer["Parameters"] = b""
    answer["Data"] = b""
    return [answer], None, 0


console._SimpleSMBServer__server.hookSmbCommand(0x34, find_close)
threading.Thread(target=console.start, daemon=True).start()

anyone = DummyAuthorizer()
anyone.add_anonymous(card, perm="elr")
known = DummyAuthorizer()
known.add_user("player", "sesame", card, perm="elr")
loop = IOLoop()
for port, who in ((4451, anyone), (4452, known)):
    FTPServer(("127.0.0.1", port), type("Ftpd", (FTPHandler,), {"authorizer": who}), ioloop=loop)
loop.loop()
