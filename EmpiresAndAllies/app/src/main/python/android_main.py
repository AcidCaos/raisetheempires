"""Entry point called from the Android app (via Chaquopy) to run the game server."""
import os
import runpy
import sys
import tempfile
import threading

_started = False
_lock = threading.Lock()


def start(game_dir, port=5005, tmp_dir=None):
    """Run empires-server.py from `game_dir`. Blocks until the server stops."""
    global _started
    with _lock:
        if _started:
            return
        _started = True
    if tmp_dir:
        os.makedirs(tmp_dir, exist_ok=True)
        os.environ["TMPDIR"] = tmp_dir
        tempfile.tempdir = tmp_dir
    os.chdir(game_dir)
    os.makedirs("instance", exist_ok=True)
    # Bundled pure-Python libraries (Flask etc.) live next to the game files.
    for path in (os.path.join(game_dir, "pydeps"), game_dir):
        if path not in sys.path:
            sys.path.insert(0, path)
    sys.argv = ["empires-server.py", "--no-popup", "--no-crash-log", "--no-compression",
                "--host", "127.0.0.1", "--port", str(port)]
    runpy.run_path(os.path.join(game_dir, "empires-server.py"), run_name="__main__")


if __name__ == "__main__":  # desktop test: python android_main.py <game_dir> [port]
    start(os.path.abspath(sys.argv[1]), int(sys.argv[2]) if len(sys.argv) > 2 else 5005)
