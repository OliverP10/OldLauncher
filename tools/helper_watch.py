"""Records a real conversation with the voice helper, to look through for bugs afterwards.

    python tools/helper_watch.py emulator-5554        until Ctrl+C
    python tools/helper_watch.py emulator-5554 600    for ten minutes

Saves what it heard, what it said and what it pressed, each with the time, in helper-recordings/, which is never put
in git. On an emulator it also saves a picture of the screen after each step. On a real tablet it takes none, as they
could show private messages, and only reads the helper's own log.
"""
import re
import subprocess
import sys
import threading
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SDK = re.search(r"sdk\.dir=(.+)", (ROOT / "local.properties").read_text()).group(1).replace("\\\\", "/").replace("\\:", ":").strip()
ADB = f"{SDK}/platform-tools/adb"
TAGS = ["Helper:V", "HelperTools:V", "HelperThinker:V", "LiveSession:V", "ScreenHelper:I", "HelperAudio:V", "AndroidRuntime:E", "*:S"]
STEP = re.compile(r"Tool \w+ ->|Turn finished|Stopping|She pressed|Couldn't|FATAL")


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    device, limit = sys.argv[1], float(sys.argv[2]) if len(sys.argv) > 2 else None
    pictures = device.startswith("emulator-")
    folder = ROOT / "helper-recordings" / time.strftime("%Y-%m-%d_%H%M%S")
    folder.mkdir(parents=True)
    # Only what happens from now on.
    log = subprocess.Popen([ADB, "-s", device, "logcat", "-v", "time", "-T", "1", *TAGS], stdout=subprocess.PIPE)
    if limit:
        threading.Timer(limit, log.kill).start()
    print(f"Recording to {folder}", flush=True)
    last = 0.0
    try:
        with open(folder / "log.txt", "w", encoding="utf-8") as out:
            for raw in log.stdout:
                line = raw.decode("utf-8", "replace").rstrip()
                out.write(f"{time.strftime('%H:%M:%S')} {line}\n")
                out.flush()
                if pictures and STEP.search(line) and time.time() - last > 1.5:
                    last = time.time()
                    with open(folder / f"{time.strftime('%H%M%S')}.png", "wb") as png:
                        subprocess.run([ADB, "-s", device, "exec-out", "screencap", "-p"], stdout=png)
    except KeyboardInterrupt:
        pass
    finally:
        log.kill()


if __name__ == "__main__":
    main()
