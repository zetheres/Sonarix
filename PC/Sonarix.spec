# -*- mode: python ; coding: utf-8 -*-
# PyInstaller recipe: builds dist\Sonarix\Sonarix.exe (no Python needed on the target PC).
import os
from PyInstaller.utils.hooks import collect_all

datas = [("assets", "assets"), ("version.txt", ".")]
binaries = []
hiddenimports = ["PIL._tkinter_finder"]
for pkg in ("customtkinter", "pyaudiowpatch", "pycaw", "comtypes", "psutil"):
    d, b, h = collect_all(pkg)
    datas += d
    binaries += b
    hiddenimports += h
if os.path.isdir("platform-tools"):          # adb, so USB mode works offline
    datas += [("platform-tools", "platform-tools")]

a = Analysis(
    ["sonarix_server.py"],
    pathex=[],
    binaries=binaries,
    datas=datas,
    hiddenimports=hiddenimports,
    hookspath=[],
    runtime_hooks=[],
    excludes=["matplotlib", "scipy", "pandas", "IPython", "pytest"],
    noarchive=False,
)
pyz = PYZ(a.pure)
exe = EXE(
    pyz,
    a.scripts,
    [],
    exclude_binaries=True,
    name="Sonarix",
    debug=False,
    bootloader_ignore_signals=False,
    strip=False,
    upx=False,
    console=False,
    icon="assets/logo.ico",
)
coll = COLLECT(exe, a.binaries, a.datas, strip=False, upx=False, name="Sonarix")
