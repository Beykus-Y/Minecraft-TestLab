#!/usr/bin/env python3
"""Stream the launched process and fail early on a broken graphics context."""
import signal
import subprocess
import sys


def main():
    process = subprocess.Popen(sys.argv[1:], stdout=subprocess.PIPE,
                               stderr=subprocess.STDOUT, text=True,
                               errors="replace", bufsize=1, start_new_session=True)

    def stop():
        if process.poll() is not None:
            return
        import os
        try:
            os.killpg(process.pid, signal.SIGTERM)
        except ProcessLookupError:
            return
        try:
            process.wait(timeout=12)
        except subprocess.TimeoutExpired:
            try:
                os.killpg(process.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
            process.wait()

    def terminate(signum, _frame):
        stop()
        raise SystemExit(128 + signum)

    signal.signal(signal.SIGTERM, terminate)
    signal.signal(signal.SIGINT, terminate)
    try:
        for line in process.stdout:
            print(line, end="", flush=True)
            if ("BackendCreationException: Failed to create window for OpenGL context" in line
                    or "BackendCreationException: OpenGL is not supported" in line):
                print("TESTLAB_BACKEND_UNAVAILABLE: no real OpenGL window", flush=True)
                stop()
                return 22
        return process.wait()
    finally:
        stop()


if __name__ == "__main__":
    sys.exit(main())
