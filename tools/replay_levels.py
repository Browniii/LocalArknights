"""Shows the operator levels the game itself used in an account's last battles (test server only).

    python tools/replay_levels.py <uid> [stageId]
"""
import base64
import io
import json
import sys
import zipfile

from test_client import Client


def squad_of(replay):
    with zipfile.ZipFile(io.BytesIO(base64.b64decode(replay))) as z:
        return json.loads(z.read(z.namelist()[0]))


if __name__ == "__main__":
    save = Client(int(sys.argv[1])).save()
    names = {i: c["charId"] for i, c in save["troop"]["chars"].items()}
    for sid, st in save["dungeon"]["stages"].items():
        if st.get("battleReplay") and (len(sys.argv) < 3 or sys.argv[2] == sid):
            journal = squad_of(st["battleReplay"]).get("journal", {})
            print(sid, journal.get("metadata", {}).get("saveTime"))
            for c in journal.get("squad", []):
                real = save["troop"]["chars"].get(str(c.get("charInstId")), {})
                print("  ", names.get(str(c.get("charInstId"))), f"in battle E{c.get('phase')} Lv{c.get('level')}",
                      f"| really E{real.get('evolvePhase')} Lv{real.get('level')}", "| skill", c.get("skillId"), c.get("skillLvl"))
