#!/usr/bin/env python3
"""Apply the PSR modifications to an apktool-decoded Screen Remote 4.4.3.22 APK.

Usage: python3 -I psr/patch.py <decoded-dir> <psr-dir>

Every edit checks that it matched exactly where it expected to; if the input is
not the 4.4.3.22 arm64-v8a release the script stops instead of guessing.
"""
import os
import re
import shutil
import sys

NEW_PACKAGE = "com.psr.app"
OLD_PACKAGE = "com.screen.remote.android"
APP_NAME = "PSR"
GUARD = "Lcom/psr/privacy/PrivacyGuard;"


def die(msg):
    sys.exit("patch.py: " + msg)


def read(path):
    with open(path, encoding="utf-8") as f:
        return f.read()


def write(path, text):
    with open(path, "w", encoding="utf-8") as f:
        f.write(text)


def replace_once(path, old, new, what):
    text = read(path)
    count = text.count(old)
    if count != 1:
        die(f"{what}: expected 1 match in {path}, found {count}")
    write(path, text.replace(old, new))
    print(f"  ok  {what}")


def patch_application(dec):
    """Install PrivacyGuard first thing in Application.onCreate."""
    path = os.path.join(dec, "smali/com/screen/remote/android/app/ScreenRemoteApp.smali")
    text = read(path)
    m = re.search(r"(\.method public final onCreate\(\)V\n\s*\.locals \d+\n)", text)
    if not m:
        die("ScreenRemoteApp.onCreate not found")
    hook = f"\n    invoke-static {{p0}}, {GUARD}->install(Landroid/app/Application;)V\n"
    write(path, text[: m.end()] + hook + text[m.end():])
    print("  ok  Application.onCreate -> PrivacyGuard.install")


def patch_force_secure(dec):
    """The app's own "allow screen capture" switch may only ever add FLAG_SECURE."""
    # MainActivity applies the setting: if allowed -> clearFlags(FLAG_SECURE).
    path = os.path.join(dec, "smali/p9.smali")
    text = read(path)
    handler = re.compile(
        r"(    check-cast p0, Lcom/screen/remote/android/app/MainActivity;\n(?:\s*\.line \d+\n)*\s*"
        r"const/16 v0, 0x2000\n(?:\s*\.line \d+\n)*\s*if-eqz p1, :cond_\w+\n(?:\s*\.line \d+\n)*\s*"
        r"invoke-virtual \{p0\}, Landroid/app/Activity;->getWindow\(\)Landroid/view/Window;\n(?:\s*\.line \d+\n)*\s*"
        r"move-result-object p0\n(?:\s*\.line \d+\n)*\s*)"
        r"invoke-virtual \{p0, v0\}, Landroid/view/Window;->clearFlags\(I\)V"
    )
    text, n = handler.subn(r"\1invoke-virtual {p0, v0}, Landroid/view/Window;->addFlags(I)V", text)
    if n != 1:
        die(f"p9: MainActivity screen-capture handler matched {n} times")
    write(path, text)
    print("  ok  MainActivity never clears FLAG_SECURE")

    # Compose DialogWrapper: SecureFlagPolicy -> setFlags(on ? SECURE : ~SECURE, SECURE).
    replace_once(
        os.path.join(dec, "smali/kq0.smali"),
        "    const/16 v0, -0x2001\n",
        "    const/16 v0, 0x2000\n",
        "Compose dialogs always FLAG_SECURE",
    )


WINDOW_CALLS = [
    (
        re.compile(r"invoke-interface \{([^}]*)\}, Landroid/view/(?:ViewManager|WindowManager);->addView\(Landroid/view/View;Landroid/view/ViewGroup\$LayoutParams;\)V"),
        "invoke-static {%s}, " + GUARD + "->addView(Landroid/view/ViewManager;Landroid/view/View;Landroid/view/ViewGroup$LayoutParams;)V",
    ),
    (
        re.compile(r"invoke-interface \{([^}]*)\}, Landroid/view/(?:ViewManager|WindowManager);->updateViewLayout\(Landroid/view/View;Landroid/view/ViewGroup\$LayoutParams;\)V"),
        "invoke-static {%s}, " + GUARD + "->updateViewLayout(Landroid/view/ViewManager;Landroid/view/View;Landroid/view/ViewGroup$LayoutParams;)V",
    ),
    (
        re.compile(r"invoke-virtual \{([^}]*)\}, Landroid/app/Dialog;->show\(\)V"),
        "invoke-static {%s}, " + GUARD + "->showDialog(Landroid/app/Dialog;)V",
    ),
]


def patch_window_calls(dec):
    """Route every window the app adds through PrivacyGuard so it gets FLAG_SECURE."""
    totals = [0] * len(WINDOW_CALLS)
    root = os.path.join(dec, "smali")
    for dirpath, _, files in os.walk(root):
        for name in files:
            if not name.endswith(".smali"):
                continue
            path = os.path.join(dirpath, name)
            text = read(path)
            changed = text
            for i, (pattern, repl) in enumerate(WINDOW_CALLS):
                changed, n = pattern.subn(lambda m, r=repl: r % m.group(1), changed)
                totals[i] += n
            if changed != text:
                write(path, changed)
    if totals[0] < 1 or totals[2] < 1:
        die(f"window call rewrite matched too little: {totals}")
    print(f"  ok  window calls routed (addView={totals[0]}, updateViewLayout={totals[1]}, Dialog.show={totals[2]})")


def patch_settings_row(dec):
    """Turn Settings > General > "Allow screen capture" into an "App lock" entry."""
    path = os.path.join(dec, "smali/vk3.smali")
    text = read(path)
    start_marker = "    iget-object v0, p1, Lcl3;->h:Ljava/lang/String;\n"
    end_marker = (
        "    invoke-static/range {v0 .. v7}, Loa2;->r(Ljava/lang/String;ZZLjava/lang/String;Lo61;Lm71;II)V\n"
    )
    if text.count(start_marker) != 1:
        die("vk3: screen-capture row not found")
    start = text.index(start_marker)
    end = text.index(end_marker, start) + len(end_marker)
    block = text[start:end]
    if "getAllowScreenCapture" not in block or block.count("Loa2;->r(") != 1:
        die("vk3: unexpected screen-capture row shape")
    # The original code restores the composer register right after the call.
    after = text[end:]
    m = re.match(r"(\s*(?:\.line \d+\s*)*)    move-object v7, v5\n", after)
    if not m:
        die("vk3: composer restore not found after row")
    after = after[m.end():]
    new_block = (
        "    new-instance v0, Lo14;\n"
        '    const-string v1, "\\u5e94\\u7528\\u9501"\n'  # 应用锁
        '    const-string v2, "App lock"\n'
        "    invoke-direct {v0, v1, v2}, Lo14;-><init>(Ljava/lang/String;Ljava/lang/String;)V\n"
        "    invoke-virtual {v0}, Lo14;->b()Ljava/lang/String;\n"
        "    move-result-object v0\n"
        "    new-instance v5, Lo14;\n"
        # 离开应用后自动锁定，需盲点口令并按返回键解锁
        '    const-string v1, "\\u79bb\\u5f00\\u5e94\\u7528\\u540e\\u81ea\\u52a8\\u9501\\u5b9a\\uff0c\\u9700\\u76f2\\u70b9\\u53e3\\u4ee4\\u5e76\\u6309\\u8fd4\\u56de\\u952e\\u89e3\\u9501"\n'
        '    const-string v2, "Locks when you leave the app; unlock with a blind tap code and Back"\n'
        "    invoke-direct {v5, v1, v2}, Lo14;-><init>(Ljava/lang/String;Ljava/lang/String;)V\n"
        "    invoke-virtual {v5}, Lo14;->b()Ljava/lang/String;\n"
        "    move-result-object v5\n"
        "    const/4 v1, 0x0\n"
        "    const/4 v2, 0x0\n"
        "    const/4 v3, 0x0\n"
        "    const/4 v4, 0x0\n"
        "    new-instance v6, Lcom/psr/privacy/OpenLockSettings;\n"
        "    invoke-direct {v6}, Lcom/psr/privacy/OpenLockSettings;-><init>()V\n"
        "    const/4 v8, 0x0\n"
        "    const/16 v9, 0x3e\n"
        "    invoke-static/range {v0 .. v9}, Loa2;->q(Ljava/lang/String;ZZZZLjava/lang/String;Ld61;Lm71;II)V\n"
        "    sget-object v8, Lpb0;->a:Lof4;\n"
    )
    write(path, text[:start] + new_block + after)
    print("  ok  settings row 'Allow screen capture' -> 'App lock'")


def patch_manifest(dec):
    path = os.path.join(dec, "AndroidManifest.xml")
    text = read(path)
    replacements = [
        (f'package="{OLD_PACKAGE}"', f'package="{NEW_PACKAGE}"'),
        (f"{OLD_PACKAGE}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION", f"{NEW_PACKAGE}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"),
        (f'android:authorities="{OLD_PACKAGE}.fileprovider"', f'android:authorities="{NEW_PACKAGE}.fileprovider"'),
        (f'android:authorities="{OLD_PACKAGE}.androidx-startup"', f'android:authorities="{NEW_PACKAGE}.androidx-startup"'),
    ]
    for old, new in replacements:
        n = text.count(old)
        if n < 1:
            die(f"manifest: '{old}' not found")
        text = text.replace(old, new)
    activity = (
        '        <activity android:name="com.psr.privacy.LockSettingsActivity" android:exported="false"'
        ' android:configChanges="keyboardHidden|orientation|screenLayout|screenSize"'
        ' android:theme="@android:style/Theme.Material.NoActionBar"/>\n'
    )
    anchor = "        <receiver android:enabled=\"true\" android:exported=\"true\" android:name=\"com.screen.remote.android.feature.settings.receiver.BootCompletedReceiver\">"
    if text.count(anchor) != 1:
        die("manifest: activity anchor not found")
    text = text.replace(anchor, activity + anchor)
    if OLD_PACKAGE + "." in re.sub(r'android:name="com\.screen\.remote\.android\.[^"]+"', "", text):
        leftovers = sorted(set(re.findall(re.escape(OLD_PACKAGE) + r"[^\"]*", text)))
        print("  note manifest still references (class names are fine):", leftovers)
    write(path, text)
    print(f"  ok  manifest package {OLD_PACKAGE} -> {NEW_PACKAGE}, lock settings activity added")


def patch_label(dec):
    for rel in ("res/values/strings.xml", "res/values-zh/strings.xml"):
        replace_once(
            os.path.join(dec, rel),
            '<string name="app_name">Screen Remote</string>',
            f'<string name="app_name">{APP_NAME}</string>',
            f"app_name in {rel}",
        )


def patch_icon(dec, psr):
    res = os.path.join(dec, "res")
    src = os.path.join(psr, "res")
    for density in ("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"):
        target = os.path.join(res, f"mipmap-{density}", "ic_launcher.png")
        if not os.path.exists(target):
            die(f"icon {target} missing")
        shutil.copyfile(os.path.join(src, f"mipmap-{density}", "ic_launcher.png"), target)
    for rel in ("drawable/psr_ring.xml", "mipmap-anydpi-v26/ic_launcher.xml"):
        os.makedirs(os.path.join(res, os.path.dirname(rel)), exist_ok=True)
        shutil.copyfile(os.path.join(src, rel), os.path.join(res, rel))
    print("  ok  launcher icon -> white ring")


def main():
    if len(sys.argv) != 3:
        die("usage: patch.py <decoded-dir> <psr-dir>")
    dec, psr = sys.argv[1], sys.argv[2]
    yml = read(os.path.join(dec, "apktool.yml"))
    if "versionName: 4.4.3.22" not in yml:
        die("this patch set targets Screen Remote 4.4.3.22 only")
    patch_application(dec)
    patch_force_secure(dec)
    patch_window_calls(dec)
    patch_settings_row(dec)
    patch_manifest(dec)
    patch_label(dec)
    patch_icon(dec, psr)


if __name__ == "__main__":
    main()
