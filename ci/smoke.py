"""在模拟器里真实点一遍主要功能，截图存到 out/。"""
import math, os, re, struct, subprocess, sys, time, wave
import xml.etree.ElementTree as ET

PKG = "com.qingting.player"
OUT = sys.argv[1]; os.makedirs(OUT, exist_ok=True)
log = open(f"{OUT}/smoke.txt", "w")
failed = []

def adb(*a, check=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=120)
    return r.stdout.decode("utf-8", "replace") + r.stderr.decode("utf-8", "replace")
def sh(c): return adb("shell", c)
def say(s): print(s, flush=True); log.write(s + "\n"); log.flush()
def shot(n):
    open(f"{OUT}/{n}.png", "wb").write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)
def nodes():
    for _ in range(4):
        sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml")
        t = subprocess.run(["adb", "exec-out", "cat", "/sdcard/u.xml"], capture_output=True).stdout.decode("utf-8", "replace")
        try: return [n.attrib for n in ET.fromstring(t[t.index("<?xml"):]).iter("node")]
        except Exception: time.sleep(1)
    return []
def find(key, nth=0):
    """按文字、描述或 id 查找。"""
    hit = [n for n in nodes() if key in (n["text"], n["content-desc"]) or n["resource-id"].endswith("/" + key)]
    return hit[nth] if len(hit) > nth else None
def center(n):
    a = list(map(int, re.findall(r"\d+", n["bounds"]))); return (a[0] + a[2]) // 2, (a[1] + a[3]) // 2
def tap(key, nth=0, wait=1.5):
    for _ in range(6):
        n = find(key, nth)
        if n:
            x, y = center(n); sh(f"input tap {x} {y}"); time.sleep(wait); return True
        time.sleep(1)
    say(f"  找不到「{key}」"); return False
def texts(): return [n["text"] for n in nodes() if n["text"]]
def ok(name, cond, extra=""):
    say(("通过  " if cond else "失败  ") + name + (f"  {extra}" if extra else ""))
    if not cond: failed.append(name); shot("fail" + str(len(failed)))
def names(): return [n["text"] for n in nodes() if n["resource-id"].endswith("/row_title")]
def media(): return sh("dumpsys media_session")
def playing(): return "state=3" in media() or "state=PLAYING" in media()

sh("mkdir -p /sdcard/Music/Rock")
for i, n in enumerate(["Alpha", "Bravo", "Charlie", "Delta", "Echo", "Foxtrot"]):
    with wave.open(f"/tmp/{n}.wav", "wb") as w:
        ch, rate = (2, 44100) if n == "Bravo" else (1, 8000)   # 剪辑用的那首是普通立体声
        w.setnchannels(ch); w.setsampwidth(2); w.setframerate(rate)
        one = b"".join(struct.pack("<h", int(6000 * math.sin(t * 2 * math.pi * 440 / rate))) * ch for t in range(rate))
        w.writeframes(one * 90)
    adb("push", f"/tmp/{n}.wav", f"/sdcard/Music/{'Rock/' if i > 3 else ''}{n}.wav")
SDK = int(sh("getprop ro.build.version.sdk"))
READ = "READ_MEDIA_AUDIO" if SDK >= 33 else "READ_EXTERNAL_STORAGE"
if SDK >= 30: sh("content call --uri content://media --method scan_volume --arg external_primary")
else:
    for f in sh("find /sdcard/Music -name '*.wav'").split(): sh(f"am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file://{f}")
time.sleep(5)

adb("logcat", "-c")
say(adb("install", "-r", sys.argv[2]).strip())
sh(f"pm grant {PKG} android.permission.{READ}"); sh(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS")
sh(f"am start -W -n {PKG}/.MainActivity"); time.sleep(4)
ok("列出歌曲", names() == ["Alpha", "Bravo", "Charlie", "Delta", "Echo", "Foxtrot"], str(names())); shot("1_main")

tap("row_fav", 0); tap("row_fav", 2); tap("我的最爱")
ok("爱心收藏", names() == ["Alpha", "Charlie"], str(names()))
tap("选择歌曲", wait=3); tap("Delta"); tap("pick_done", wait=2)
ok("批量选择最爱", names() == ["Alpha", "Charlie", "Delta"], str(names())); shot("2_fav")

tap("文件夹"); tap("新建"); sh("input text Run"); time.sleep(1); tap("确定", wait=3) or tap("确定")
tap("Bravo"); tap("pick_done", wait=2)
ok("新建文件夹", names() == ["Bravo"], str(names()))
sh("input keyevent BACK"); time.sleep(1); tap("从手机添加", wait=2); shot("3_folders")
r = [n for n in nodes() if n["text"].startswith("Rock")]
if r: sh("input tap %d %d" % center(r[0])); time.sleep(1)
tap("添加"); tap("Rock")
ok("手机文件夹", names() == ["Echo", "Foxtrot"], str(names()))

tap("全部"); tap("排序"); tap("自定义（拖动调整）", wait=3)
h = [center(n) for n in nodes() if n["content-desc"] == "拖动把手"]
if len(h) > 3:
    # 分步移动，模拟真实手指
    (x, y0), (_, y1) = h[0], h[3]
    if SDK >= 30:
        sh(f"input motionevent DOWN {x} {y0}")
        for k in range(1, 13): sh(f"input motionevent MOVE {x} {y0 + (y1 - y0) * k // 12}")
        time.sleep(.5); shot("4_drag"); sh(f"input motionevent UP {x} {y1}")
    else: sh(f"input swipe {x} {y0} {x} {y1} 2500")
    time.sleep(1)
tap("完成", wait=2)
ok("拖动排序", names() == ["Bravo", "Charlie", "Delta", "Alpha", "Echo", "Foxtrot"], str(names()))

tap("row_title", 0, 3)
ok("播放", playing())
tap("mini_play"); tap("mini_title", 0, 2); shot("5_now"); pp = find("now_play"); tap("now_next", wait=2); sh("input tap %d %d" % center(pp)); time.sleep(2)   # 暂停后界面静止，才读得到
ok("下一首跟随自定义顺序", (find("now_title") or {}).get("text") == "Charlie", str((find("now_title") or {}).get("text")))
ORDER = ["Bravo", "Charlie", "Delta", "Alpha", "Echo", "Foxtrot"]
W = int(re.findall(r"\d+", sh("wm size"))[-2]); cx, cy = center(find("now_art"))
def title():   # 直接问媒体会话当前是哪首，不依赖界面读取
    m = re.search(r"description=([^,\n]+)", media())
    return m[1].strip() if m else None
t0 = title()
sh(f"input swipe {int(W * .85)} {cy} {int(W * .15)} {cy} 150"); time.sleep(4)
t1 = title()
ok("播放页左滑切到下一首", t0 in ORDER and t1 == ORDER[(ORDER.index(t0) + 1) % len(ORDER)], f"{t0} -> {t1}")
sh(f"input swipe {int(W * .15)} {cy} {int(W * .85)} {cy} 150"); time.sleep(4)
t2 = title()
ok("播放页右滑回到上一首", t2 == t0, f"{t1} -> {t2}")
tap("now_sound", wait=2); tap("摇滚"); shot("6_sound")
ok("音效", "+5 dB" in texts()); sh("input keyevent BACK"); time.sleep(1); sh("input keyevent BACK"); time.sleep(1)

tap("mini_play")
sh("input keyevent HOME"); time.sleep(2)
ok("后台继续播放", playing())
sh("cmd statusbar expand-notifications"); time.sleep(3); shot("7_notification")
seen = [n["content-desc"] for n in nodes()] + texts()
ok("通知栏显示播放器", "Charlie" in seen, "")
fav = next((n for n in nodes() if n["content-desc"] in ("加入最爱", "取消最爱")), None)
ok("通知栏有收藏按钮", fav is not None)
sh("cmd statusbar collapse"); sh("input keyevent MEDIA_PAUSE"); time.sleep(1); ok("耳机按键暂停", not playing())

sh(f"am start -n {PKG}/.MainActivity"); time.sleep(2)
tap("账号与更新", wait=2); shot("8_settings")
tap("检查更新", wait=8); shot("9_update")
ok("发现并下载更新", "更新到 1.3-1" in texts(), str([t for t in texts() if "版" in t]))
tap("backup_connect", wait=4); shot("10_picker")
tap("SAVE", wait=5) or tap("Save", wait=5)
ok("连接备份文件", any("上次备份" in t for t in texts()), str([t for t in texts() if "备份" in t][:2])); shot("11_backup")
b = sh("cat /sdcard/Download/qingting-backup.json /sdcard/Documents/qingting-backup.json /sdcard/qingting-backup.json 2>/dev/null")
ok("备份内容", '"t":"Alpha"' in b and '"name":"Run"' in b and '"path"' in b, b[:300])

# 清空数据后恢复，相当于换手机
sh("input keyevent HOME"); time.sleep(3); sh(f"pm clear {PKG}")
sh(f"pm grant {PKG} android.permission.{READ}"); sh(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS")
sh(f"am start -W -n {PKG}/.SettingsActivity"); sh(f"am start -W -n {PKG}/.MainActivity"); time.sleep(4)
tap("账号与更新", wait=2); tap("backup_restore", wait=4); shot("12_open")
tap("qingting-backup.json", wait=5); shot("13_restored"); sh("input keyevent BACK"); time.sleep(2)
ok("恢复后的顺序", names() == ["Bravo", "Charlie", "Delta", "Alpha", "Echo", "Foxtrot"], str(names()))
tap("我的最爱"); ok("恢复后的最爱", names() == ["Alpha", "Charlie", "Delta"], str(names()))
tap("文件夹"); ok("恢复后的文件夹", {"Run", "Rock"} <= set(texts()), str(texts()[-8:]))

# 剪辑：拖动右边界到大约三分之一，加淡入淡出，保存
tap("全部"); tap("row_more", 0, 1); tap("剪辑", wait=4)
n = find("wave"); x0, y0, x1, y1 = map(int, re.findall(r"\d+", n["bounds"]))
d = int(re.findall(r"\d+", sh("wm density"))[-1]) / 160   # 从圆点处开始拖
sh(f"input swipe {int(x1 - 36 * d)} {int(y0 + 11 * d)} {x0 + (x1 - x0) // 3} {y0 + 60} 800"); time.sleep(1)
sh(f"input swipe {int(x0 + 36 * d)} {int(y1 - 11 * d)} {x0 + (x1 - x0) // 6} {y1 - 60} 800"); time.sleep(1)
tap("start_more"); tap("fade_in"); tap("fade_out"); shot("14_clip")
span = (find("clip_length") or {}).get("text", ""); say("  " + span)
tap("clip_play", wait=2); shot("15_preview"); time.sleep(1); tap("clip_play")
sh(f"pm grant {PKG} android.permission.WRITE_EXTERNAL_STORAGE") if SDK < 29 else None
tap("clip_save", wait=2); shot("16_save"); tap("保存", wait=0); began = time.time()
while time.time() - began < 120:
    f = [x for x in nodes() if x["resource-id"].endswith("/clip_save")]
    if not f: break
    time.sleep(1)
say(f"  保存用时约 {time.time() - began:.0f} 秒"); time.sleep(3)
q = sh("content query --uri content://media/external/audio/media --projection title:duration:is_music --where \"title like '%剪辑%'\"")
m = re.search(r"duration=(\d+)", q); t = re.search(r"(\d+):(\d+)\.(\d)", span)
want = (int(t[1]) * 60 + int(t[2])) * 1000 + int(t[3]) * 100 if t else -1
ok("剪辑另存为新歌", bool(m) and abs(int(m[1]) - want) < 250, q.strip() + f" 期望 {want}")
ok("剪辑出现在列表", any("剪辑" in x for x in names()), str(names())); shot("17_after")
path = sh("find /sdcard/Music -name '*.m4a'").strip(); adb("pull", path.splitlines()[0] if path else "x", f"{OUT}/clip.m4a")

# 自动更新：第一次要确认，第二次离开 App 后静默安装
def code(): return re.search(r"versionCode=(\d+)", sh(f"dumpsys package {PKG}"))[1]
sh(f"appops set {PKG} REQUEST_INSTALL_PACKAGES allow")
sh(f"am force-stop {PKG}"); sh(f"am start -W -n {PKG}/.MainActivity"); time.sleep(8); shot("18_banner")
tap("update", wait=5); shot("19_confirm"); (SDK < 31 and tap("INSTALL", wait=12)) or tap("Update", wait=12)
ok("更新安装成功", code() == "3", code())
sh(f"am start -W -n {PKG}/.MainActivity"); time.sleep(10)
ok("更新后数据还在", names()[:3] == ["Bravo", "Charlie", "Delta"], str(names()))
sh("input keyevent HOME"); time.sleep(20)
if SDK >= 31: ok("离开后静默更新", code() == "4", code())

crash = adb("logcat", "-d", "-b", "crash"); open(f"{OUT}/crash.txt", "w").write(crash)
ok("没有崩溃", PKG not in crash)
say(f"共 {len(failed)} 项失败"); sys.exit(bool(failed))
