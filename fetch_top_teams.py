import argparse
import json
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any, Dict, List, Optional

BASE_URL = "https://gamewith-tool.s3.ap-northeast-1.amazonaws.com/pokemon-champions"
HEADERS = {"User-Agent": "Mozilla/5.0"}

# GameWithの標準性格IDマッピング（該当しない場合はNoneで安全にスキップ）
NATURE_ID_MAP: Dict[str, str] = {
    "1": "さみしがり", "2": "いじっぱり", "3": "やんちゃ", "4": "ゆうかん",
    "5": "ずぶとい", "6": "わんぱく", "7": "のうてんき", "8": "のんき",
    "9": "ひかえめ", "10": "おっとり", "11": "うっかりや", "12": "れいせい",
    "13": "おだやか", "14": "おとなしい", "15": "しんちょう", "16": "なまいき",
    "17": "おくびょう", "18": "せっかち", "19": "ようき", "20": "むじゃき",
    "21": "てれや", "22": "がんばりや", "23": "すなお", "24": "きまぐれ", "25": "まじめ",
}


def fetch_json(url: str) -> Any:
    req = urllib.request.Request(url, headers=HEADERS)
    with urllib.request.urlopen(req, timeout=20) as res:
        return json.loads(res.read().decode("utf-8", errors="ignore"))


def load_master_map(kind: str) -> Dict[str, str]:
    data = fetch_json(f"{BASE_URL}/master-{kind}.json")
    return {str(item["id"]): str(item["n"]).strip() for item in data if "id" in item and "n" in item}


def extract_member_list(entry: Dict[str, Any]) -> List[Dict[str, Any]]:
    for key in ("p", "pk", "pokemon", "members", "party"):
        val = entry.get(key)
        if isinstance(val, list) and val and isinstance(val[0], dict):
            return val
    for val in entry.values():
        if isinstance(val, list) and val and isinstance(val[0], dict) and "id" in val[0]:
            return val
    return []


def clean_label(val: Optional[str]) -> Optional[str]:
    if not val or val in ("なし", "不明", "-"):
        return None
    return val


def convert_season(
    season: str,
    mode: str,
    pokemon_map: Dict[str, str],
    item_map: Dict[str, str],
    move_map: Dict[str, str],
    ability_map: Dict[str, str],
) -> List[Dict[str, Any]]:
    filename = f"structure-data-{season}-{mode}.json"
    url = f"{BASE_URL}/{urllib.parse.quote(filename)}"
    raw_teams = fetch_json(url)
    if not isinstance(raw_teams, list):
        return []

    converted: List[Dict[str, Any]] = []
    for idx, entry in enumerate(raw_teams):
        if not isinstance(entry, dict):
            continue
        raw_members = extract_member_list(entry)
        members: List[Dict[str, Any]] = []

        for m in raw_members:
            name = clean_label(pokemon_map.get(str(m.get("id", ""))))
            if not name:
                continue

            item = clean_label(item_map.get(str(m.get("i", ""))))
            ability = clean_label(ability_map.get(str(m.get("a", "")))) or ""
            moves = [
                mv for mid in (m.get("mo") or [])
                if (mv := clean_label(move_map.get(str(mid)))) is not None
            ]

            ev_raw = m.get("e") or []
            if isinstance(ev_raw, list) and len(ev_raw) >= 6:
                ev = {
                    "hp": int(ev_raw[0] or 0),
                    "atk": int(ev_raw[1] or 0),
                    "def": int(ev_raw[2] or 0),
                    "spa": int(ev_raw[3] or 0),
                    "spd": int(ev_raw[4] or 0),
                    "spe": int(ev_raw[5] or 0),
                }
            else:
                ev = {"hp": 0, "atk": 0, "def": 0, "spa": 0, "spd": 0, "spe": 0}

            nature = NATURE_ID_MAP.get(str(m.get("na", "")), "")

            members.append({
                "name": name,
                "item": item,
                "ability": ability,
                "nature": nature,
                "ev": ev,
                "moves": moves[:4],
            })

        if len(members) >= 3:
            rank = entry.get("r") or entry.get("rank") or (idx + 1)
            converted.append({
                "title": f"{season} #{rank}",
                "season": season,
                "rank": rank,
                "members": members,
            })

    return converted


def main() -> None:
    parser = argparse.ArgumentParser(description="GameWith 上位構築データを top_teams.json へ変換")
    parser.add_argument("--seasons", nargs="+", default=["M-8"], help="取得するシーズン（例: M-8 M-7 M-6）")
    parser.add_argument("--mode", type=str, default="single", choices=["single", "double"], help="ルール")
    parser.add_argument("--out", type=str, default="top_teams.json", help="出力JSONパス")
    args = parser.parse_args()

    print("マスタデータ取得中...")
    pokemon_map = load_master_map("pokemon")
    item_map = load_master_map("item")
    move_map = load_master_map("move")
    ability_map = load_master_map("ability")

    all_teams: List[Dict[str, Any]] = []
    for season in args.seasons:
        try:
            teams = convert_season(season, args.mode, pokemon_map, item_map, move_map, ability_map)
            print(f"[{season}] {len(teams)}パーティを取得しました")
            all_teams.extend(teams)
        except Exception as e:
            print(f"[警告] {season} の取得に失敗しました: {e}")

    out_path = Path(args.out)
    out_path.write_text(json.dumps(all_teams, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"完了: 合計 {len(all_teams)}パーティ -> {out_path.resolve()}")


if __name__ == "__main__":
    main()