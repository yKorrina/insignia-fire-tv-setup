"""Talks to the TV over the network (ADB). Normally you run this through setup.bat, undo.bat or tv.bat."""
import base64
import datetime
import glob
import hashlib
import os
import shutil
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
IP_FILE = os.path.join(ROOT, "tv-ip.txt")
APP_LIST = os.path.join(ROOT, "apps-to-disable.txt")
TURNED_OFF = os.path.join(ROOT, "backups", "turned-off.txt")
APK = os.path.join(ROOT, "apk", "home-screen.apk")
LAUNCHER_SRC = os.path.join(ROOT, "launcher")
KEY_DIR = os.path.join(os.path.expanduser("~"), ".insignia-tv")

PKG = "com.gathin.tvhome"
REDIRECT = PKG + "/" + PKG + ".HomeRedirectService"
MODEL = "AFTHY7ABBA"  # Insignia NS-43F501NA26

HELP = """
  tv setup                  turn off the apps in apps-to-disable.txt and install the new home screen
  tv undo                   turn everything back on and go back to Amazon's home screen
  tv enable <app>           turn one app back on      e.g.  tv enable com.netflix.ninja
  tv disable <app>          turn one app off
  tv install                (re)install just the home screen app
  tv wallpaper <picture>    set a background picture  e.g.  tv wallpaper C:\\Users\\me\\Pictures\\beach.jpg
  tv wallpaper off          back to plain black
  tv screenshot             save a screenshot of the TV into the screenshots folder
  tv build                  rebuild the home screen from the launcher folder (needs Android Studio)
  tv ip                     change the TV's IP address
  tv info                   check the connection and show the TV model
"""


# ---------- connecting ----------

def ask(question):
    try:
        return input(question + " [y/N] ").strip().lower() in ("y", "yes")
    except EOFError:
        return False


def get_ip(force_new=False):
    if not force_new and os.path.exists(IP_FILE):
        ip = open(IP_FILE).read().strip()
        if ip:
            return ip
    print("What's the TV's IP address?")
    print("(on the TV: Settings > Device & Software > About > Network)")
    while True:
        ip = input("IP address: ").strip()
        parts = ip.split(".")
        if len(parts) == 4 and all(p.isdigit() and 0 <= int(p) <= 255 for p in parts):
            break
        print("That doesn't look right, it should look like 192.168.1.50")
    with open(IP_FILE, "w") as f:
        f.write(ip + "\n")
    return ip


def connect():
    from adb_shell.adb_device import AdbDeviceTcp
    from adb_shell.auth.keygen import keygen
    from adb_shell.auth.sign_pythonrsa import PythonRSASigner

    ip = get_ip()
    os.makedirs(KEY_DIR, exist_ok=True)
    key = os.path.join(KEY_DIR, "adbkey")
    if not os.path.exists(key):
        keygen(key)
    signer = PythonRSASigner(open(key + ".pub").read(), open(key).read())

    print(f"Connecting to the TV at {ip}...")
    print("If the TV asks to allow debugging, tick 'Always allow from this computer' and press OK.")
    dev = AdbDeviceTcp(ip, 5555, default_transport_timeout_s=30.0)
    try:
        dev.connect(rsa_keys=[signer], transport_timeout_s=30.0, auth_timeout_s=120.0)
    except Exception as e:
        print(f"\nCouldn't connect ({type(e).__name__}: {e})")
        print("Things to check:")
        print("  - the TV is on and on the same network as this PC")
        print("  - ADB Debugging is on (Settings > Device & Software > Developer Options).")
        print("    It turns itself off when the TV restarts. Turning it off and on again helps too.")
        print(f"  - the IP is right ({ip}). Run 'tv ip' to change it.")
        sys.exit(1)
    return dev


class TV:
    def __init__(self):
        self.dev = connect()

    def sh(self, cmd, timeout=120):
        return self.dev.shell(cmd, read_timeout_s=float(timeout)) or ""

    def push(self, local, remote):
        """Sends a file in base64 pieces (works even where adb push doesn't) and checks it arrived intact."""
        data = open(local, "rb").read()
        chunk = 48 * 1024
        tmp = remote + ".b64"
        self.sh(f"rm -f '{remote}' '{tmp}'")
        n = (len(data) + chunk - 1) // chunk
        for i in range(n):
            part = base64.b64encode(data[i * chunk:(i + 1) * chunk]).decode()
            if f"ok{i}" not in self.sh(f"echo '{part}' >> '{tmp}' && echo ok{i}", 60):
                print("\nSending the file failed, try again.")
                sys.exit(1)
            print(f"\r  sending {os.path.basename(local)}: {100 * (i + 1) // n}%", end="", flush=True)
        print()
        out = self.sh(f"base64 -d '{tmp}' > '{remote}' && rm '{tmp}' && md5sum '{remote}'")
        if not out.strip() or out.split()[0] != hashlib.md5(data).hexdigest():
            print("The file got corrupted on the way, try again.")
            sys.exit(1)

    def close(self):
        self.dev.close()


def check_model(tv):
    model = tv.sh("getprop ro.product.model").strip()
    if model != MODEL:
        print(f"\nHeads up: this TV says it's '{model}'. These scripts were made for the Insignia")
        print(f"NS-43F501NA26 ({MODEL}). Other Fire TVs will probably work but I haven't tried them.")
        if not ask("Keep going anyway?"):
            sys.exit(0)


# ---------- app list ----------

def read_list(path):
    pkgs = []
    if not os.path.exists(path):
        return pkgs
    for line in open(path, encoding="utf-8"):
        line = line.split("#", 1)[0].strip()
        if line:
            pkgs.append(line.split()[0])
    return pkgs


def remember_turned_off(pkg):
    os.makedirs(os.path.dirname(TURNED_OFF), exist_ok=True)
    if pkg not in read_list(TURNED_OFF):
        with open(TURNED_OFF, "a", encoding="utf-8") as f:
            f.write(pkg + "\n")


def result(out, word):
    out = out.strip()
    if word in out:
        return "ok"
    if "Unknown package" in out or "not found" in out.lower():
        return "not on this TV, skipped"
    if "SecurityException" in out or "Cannot" in out:
        return "Fire OS won't allow it, skipped"
    return out.splitlines()[-1] if out else "no answer"


def disable(tv, pkg):
    status = result(tv.sh(f"pm disable-user --user 0 {pkg}"), "disabled")
    if status == "ok":
        remember_turned_off(pkg)
    print(f"  {pkg:40} {status}")


def enable(tv, pkg):
    print(f"  {pkg:40} {result(tv.sh(f'pm enable {pkg}'), 'enabled')}")


def backup(tv):
    """Saves what the TV looked like before we changed anything (stays on this PC)."""
    folder = os.path.join(ROOT, "backups")
    os.makedirs(folder, exist_ok=True)
    stamp = datetime.datetime.now().strftime("%Y-%m-%d_%H%M")
    path = os.path.join(folder, f"before-setup_{stamp}.txt")
    with open(path, "w", encoding="utf-8") as f:
        for title, cmd in (("model", "getprop ro.product.model"),
                           ("software", "getprop ro.build.display.id"),
                           ("apps that were already off", "pm list packages -d"),
                           ("all apps", "pm list packages -f"),
                           ("accessibility services", "settings get secure enabled_accessibility_services")):
            f.write(f"## {title}\n{tv.sh(cmd).strip()}\n\n")
    print(f"Saved a backup of the TV's app list to backups\\{os.path.basename(path)}")


# ---------- home screen ----------

def install_launcher(tv):
    if not os.path.exists(APK):
        print("apk\\home-screen.apk is missing. Run 'tv build' first.")
        return False
    print("\nInstalling the new home screen...")
    tv.push(APK, "/data/local/tmp/home-screen.apk")
    out = tv.sh("pm install -r /data/local/tmp/home-screen.apk", 300)
    if "UPDATE_INCOMPATIBLE" in out or "signatures do not match" in out:
        print("The home screen already on the TV was built on a different computer, so it has to be")
        print("removed before this one goes on. You'll lose your dock order.")
        if ask("Remove it and install this one?"):
            tv.sh(f"pm uninstall {PKG}")
            out = tv.sh("pm install -r /data/local/tmp/home-screen.apk", 300)
    tv.sh("rm -f /data/local/tmp/home-screen.apk")
    if "Success" not in out:
        print("Install failed: " + out.strip())
        return False

    # location = lets it show the Wi-Fi name, storage = wallpaper, secure settings = the Home button switch
    for perm in ("ACCESS_FINE_LOCATION", "READ_EXTERNAL_STORAGE", "WRITE_SECURE_SETTINGS"):
        tv.sh(f"pm grant {PKG} android.permission.{perm}")
    # Fire OS won't let you change the home app, so this little service opens ours whenever Amazon's shows up
    tv.sh(f"settings put secure enabled_accessibility_services {REDIRECT}")
    tv.sh("settings put secure accessibility_enabled 1")
    tv.sh(f"am start -n {PKG}/.MainActivity")
    print("Home screen installed. Press Home on the remote to try it.")
    return True


# ---------- commands ----------

def cmd_setup():
    tv = TV()
    check_model(tv)
    backup(tv)
    pkgs = read_list(APP_LIST)
    print(f"\nTurning off {len(pkgs)} apps...")
    for p in pkgs:
        disable(tv, p)  # one at a time on purpose, Fire OS sometimes drops chained pm commands
    install_launcher(tv)
    tv.close()
    print("\nAll done. If something's missing that you wanted, run:  tv enable <app name>")


def cmd_undo():
    tv = TV()
    pkgs = list(dict.fromkeys(read_list(APP_LIST) + read_list(TURNED_OFF)))
    print(f"Turning {len(pkgs)} apps back on...")
    for p in pkgs:
        enable(tv, p)
    tv.sh("pm enable com.amazon.tv.launcher")
    tv.sh("settings delete secure enabled_accessibility_services")
    tv.sh("settings put secure accessibility_enabled 0")
    print("\nThe Home button goes to Amazon's home screen again.")
    if ask("Delete the new home screen app too?"):
        print("  " + tv.sh(f"pm uninstall {PKG}").strip())
    tv.sh("input keyevent KEYCODE_HOME")
    tv.close()
    if os.path.exists(TURNED_OFF):
        os.remove(TURNED_OFF)
    print("Done.")


def cmd_wallpaper(arg):
    turning_off = arg.lower() in ("off", "none", "black")
    if not turning_off and not os.path.isfile(arg):
        print(f"Can't find {arg}")
        sys.exit(1)
    tv = TV()
    tv.sh("mkdir -p /sdcard/tvhome")
    if turning_off:
        tv.sh("rm -f /sdcard/tvhome/wallpaper.jpg /sdcard/tvhome/wallpaper.png")
        print("Wallpaper removed.")
    else:
        ext = ".png" if arg.lower().endswith(".png") else ".jpg"
        tv.sh("rm -f /sdcard/tvhome/wallpaper.jpg /sdcard/tvhome/wallpaper.png")
        tv.push(arg, "/sdcard/tvhome/wallpaper" + ext)
        print("Wallpaper set. 1920x1080 pictures look best.")
    print("Press Home on the remote to see it.")
    tv.close()


def cmd_screenshot():
    tv = TV()
    tv.sh("screencap -p /data/local/tmp/shot.png")
    data = base64.b64decode("".join(tv.sh("base64 /data/local/tmp/shot.png", 180).split()))
    tv.sh("rm -f /data/local/tmp/shot.png")
    tv.close()
    folder = os.path.join(ROOT, "screenshots")
    os.makedirs(folder, exist_ok=True)
    path = os.path.join(folder, datetime.datetime.now().strftime("tv_%Y-%m-%d_%H%M%S.png"))
    with open(path, "wb") as f:
        f.write(data)
    print(f"Saved {path}")
    print("(it comes out black while an HDMI input is showing, Fire OS blocks that)")


def find_first(paths):
    for p in paths:
        for hit in sorted(glob.glob(p), reverse=True):
            if os.path.isdir(hit):
                return hit
    return None


def cmd_build():
    java = os.environ.get("JAVA_HOME") or find_first([
        r"C:\Program Files\Android\Android Studio\jbr",
        r"C:\Program Files\Java\jdk-17*",
        r"C:\Program Files\Eclipse Adoptium\jdk-17*",
        r"C:\Program Files\Microsoft\jdk-17*"])
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or find_first([
        os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk")])
    if not java or not sdk:
        print("Building needs Java 17 and the Android SDK. The easy way to get both is to install")
        print("Android Studio (developer.android.com/studio) and open it once so it downloads the SDK.")
        sys.exit(1)
    props = os.path.join(LAUNCHER_SRC, "local.properties")
    if not os.path.exists(props):
        with open(props, "w") as f:
            f.write("sdk.dir=" + sdk.replace("\\", "/") + "\n")
    gradlew = os.path.join(LAUNCHER_SRC, "gradlew.bat" if os.name == "nt" else "gradlew")
    print("Building (the first time downloads a bunch of stuff and takes a few minutes)...")
    env = dict(os.environ, JAVA_HOME=java)
    if subprocess.run([gradlew, "assembleDebug", "--console=plain", "-q"], cwd=LAUNCHER_SRC, env=env).returncode:
        print("Build failed, see the errors above.")
        sys.exit(1)
    shutil.copy(os.path.join(LAUNCHER_SRC, "app", "build", "outputs", "apk", "debug", "app-debug.apk"), APK)
    print("Built apk\\home-screen.apk. Run 'tv install' to put it on the TV.")


def main():
    args = sys.argv[1:]
    cmd = args[0].lower() if args else "help"
    if cmd == "setup":
        cmd_setup()
    elif cmd == "undo":
        cmd_undo()
    elif cmd in ("enable", "disable") and len(args) == 2:
        tv = TV()
        (enable if cmd == "enable" else disable)(tv, args[1])
        tv.close()
    elif cmd == "install":
        tv = TV()
        install_launcher(tv)
        tv.close()
    elif cmd == "wallpaper" and len(args) == 2:
        cmd_wallpaper(args[1])
    elif cmd == "screenshot":
        cmd_screenshot()
    elif cmd == "build":
        cmd_build()
    elif cmd == "ip":
        print(f"Saved {get_ip(force_new=True)}")
    elif cmd == "info":
        tv = TV()
        print("Connected. Model: " + tv.sh("getprop ro.product.model").strip()
              + ", software: " + tv.sh("getprop ro.build.display.id").strip())
        tv.close()
    else:
        print(HELP)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        print("\nStopped.")
