"""Accept file transfers from the Kotlin integration test using the official CLI."""
import errno
import os
import pty
import signal
import subprocess
import sys
import tty

cli, destination, port, config = sys.argv[1:]
env = dict(os.environ, XDG_CONFIG_HOME=config, NO_COLOR="1", TERM="xterm-256color")
def stop(_signal, _frame):
    raise SystemExit


signal.signal(signal.SIGTERM, stop)
master, slave = pty.openpty()
tty.setraw(slave)
with subprocess.Popen(
    [cli, "--alias", "CLI Oficial", "--port", port, "--destination", destination],
    stdin=slave, stdout=slave, stderr=slave, env=env,
) as receiver:
    os.close(slave)
    try:
        prompt = b"Accept? Y/N/P"
        seen = b""
        while True:
            try:
                block = os.read(master, 4096)
            except OSError as error:
                if error.errno != errno.EIO:
                    raise
                break
            if not block:
                break
            seen += block
            if prompt in seen:
                os.write(master, b"y")
                seen = b""
            seen = seen[-len(prompt):]
    finally:
        os.close(master)
        if receiver.poll() is None:
            receiver.terminate()
