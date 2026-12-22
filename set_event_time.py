"""
Interactive time-travel tool for LocalArknights (CN Windows).
Updates timer.set_server_time in LocalArknights_rootlocation/config.json
so you can rerun any collab event or historical banner with one command.
"""

import datetime
import json
import pathlib
import sys

CONFIG_PATH = pathlib.Path(__file__).resolve().parent / "LocalArknights_rootlocation" / "config.json"

PRESETS = [
    ("0", "Current real time (default)", "-1", "Normal live server time"),
    ("1", "Rainbow Six Siege 1 (Originium Dust, 2021-03)", "1615464000", "act17d0 + LINKAGE_17_0_1 (Ash/Frost/Blitz/Tachanka)"),
    ("2", "Rainbow Six Siege 1 Rerun (2024-03)", "1711180800", "act1r6sre + LINKAGE_48_0_3"),
    ("3", "Rainbow Six Siege 2 (Lucent Arrowhead, 2024-03)", "1709971200", "act32side + LINKAGE_48_0_1 (Ela/Doc/Iana/Fuze)"),
    ("4", "Monster Hunter 1 (A Flurry to the Flame, 2023-03)", "1678348800", "act24side + LINKAGE_36_0_1 (Kirin R Yato / Rathalos S Noir Corne)"),
    ("5", "Monster Hunter 1 Rerun (2026-06)", "1781683200", "act24sre + LINKAGE_74_0_3"),
    ("6", "Monster Hunter 2 (act50side, 2026-06)", "1780444800", "act50side + LINKAGE_74_0_1"),
    ("7", "Dungeon Meshi (Delicious on Terra, 2024-09)", "1725436800", "act36side + LINKAGE_54_0_1 (Marcille/Laios/Chilchuck/Senshi)"),
    ("8", "BanG Dream! Ave Mujica (act45side, 2025-09)", "1757145600", "act45side + LINKAGE_65_0_1"),
    ("9", "2026 Collab (act54side, 2026-09)", "1788652800", "act54side + LINKAGE_77_0_1"),
]


def set_time(val: str) -> None:
    cfg = json.loads(CONFIG_PATH.read_text(encoding="utf-8"))
    cfg.setdefault("timer", {})["set_server_time"] = str(val)
    for key in ("event_id", "region", "stop_at"):
        cfg["timer"].pop(key, None)
    CONFIG_PATH.write_text(json.dumps(cfg, ensure_ascii=False, indent=4), encoding="utf-8")
    print(f"\n[OK] timer.set_server_time set to: {val}")
    if val != "-1":
        dt = datetime.datetime.fromtimestamp(int(val), datetime.timezone.utc)
        print(f"     UTC date: {dt.strftime('%Y-%m-%d %H:%M:%S')}")
    print("     Restart start_server.bat (or type /reload in the server console) to apply.")


def main():
    cfg = json.loads(CONFIG_PATH.read_text(encoding="utf-8"))
    cur = cfg.get("timer", {}).get("set_server_time", "-1")
    print("============================================================")
    print("  LocalArknights Event / Banner Time-Travel Selector")
    print("============================================================")
    print(f"Current timer.set_server_time: {cur}\n")
    for key, name, ts, desc in PRESETS:
        print(f"  [{key}] {name}")
        print(f"      {desc}")
    print("  [c] Custom date (YYYY-MM-DD)")
    print("  [q] Quit\n")

    choice = input("Select preset (0-9, c, q): ").strip().lower()
    if choice == "q":
        return
    if choice == "c":
        date_str = input("Enter UTC date (YYYY-MM-DD): ").strip()
        try:
            dt = datetime.datetime.strptime(date_str, "%Y-%m-%d").replace(hour=12, tzinfo=datetime.timezone.utc)
            set_time(str(int(dt.timestamp())))
        except ValueError:
            print("[ERROR] Invalid date format. Use YYYY-MM-DD.")
            sys.exit(1)
        return

    for key, name, ts, _ in PRESETS:
        if choice == key:
            print(f"Selected: {name}")
            set_time(ts)
            return
    print("[ERROR] Invalid selection.")


if __name__ == "__main__":
    main()
