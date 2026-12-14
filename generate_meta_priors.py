#!/usr/bin/env python3
"""
championsbattledata.com 公開API + champs.pokedb.tokyo 公式オープンデータから
Androidアプリ用の app/src/main/assets/meta_priors.json を自動生成するスクリプト。

- 全ポケモンを取得（--top-n 0 既定）
- 使用率上位30位（--full-top-n 30 既定）は技・持ち物・特性・配分・相方を全件取り込む
- 31位以降も技10・持ち物10・特性10・配分10・相方10の採用率(%)付きで出力する

利用データクレジット:
- Battle data provided by Pokémon Champions Battle Data (https://championsbattledata.com/)
- Top ranked team open data provided by バトルデータベース チャンピオンズ (https://champs.pokedb.tokyo/)
"""

from __future__ import annotations

import argparse
import csv
import json
import re
import sqlite3
import sys
import time
import urllib.error
import urllib.request
from collections import Counter, defaultdict
from pathlib import Path
from typing import Any

USER_AGENT = "PokemonChampionsBattleSupport-MetaPriorGenerator/1.3 (personal-tool)"

CHAMPIONS_API_BASE = "https://championsbattledata.com/api"
POKEDB_OPENDATA_BASE = "https://champs.pokedb.tokyo/opendata"
POKEAPI_CSV_BASE = "https://raw.githubusercontent.com/PokeAPI/pokeapi/master/data/v2/csv"

POKEAPI_FILES = {
    "species": "pokemon_species_names.csv",
    "moves": "move_names.csv",
    "abilities": "ability_names.csv",
    "items": "item_names.csv",
}

STAT_NAME_TO_CODE = {
    "attack": "ATK",
    "atk": "ATK",
    "defense": "DEF",
    "def": "DEF",
    "sp. atk": "SPA",
    "sp.atk": "SPA",
    "special attack": "SPA",
    "spa": "SPA",
    "sp. def": "SPD",
    "sp.def": "SPD",
    "special defense": "SPD",
    "spd": "SPD",
    "speed": "SPE",
    "spe": "SPE",
}

NATURE_JA_MAP = {
    "adamant": "いじっぱり",
    "jolly": "ようき",
    "modest": "ひかえめ",
    "timid": "おくびょう",
    "bold": "ずぶとい",
    "impish": "わんぱく",
    "calm": "おだやか",
    "careful": "しんちょう",
    "relaxed": "のんき",
    "sassy": "なまいき",
    "brave": "ゆうかん",
    "quiet": "れいせい",
    "naive": "むじゃき",
    "hasty": "せっかち",
    "lonely": "さみしがり",
    "naughty": "やんちゃ",
    "mild": "おっとり",
    "rash": "うっかりや",
    "lax": "のうてんき",
    "gentle": "おとなしい",
    "serious": "まじめ",
    "hardy": "がんばりや",
    "docile": "すなお",
    "bashful": "てれや",
    "quirky": "きまぐれ",
}

EXTRA_ITEM_JA = {
    "heavy-duty boots": "あつぞこブーツ",
    "booster energy": "ブーストエナジー",
    "loaded dice": "いかさまダイス",
    "clear amulet": "クリアチャーム",
    "covert cloak": "おんみつマント",
    "mirror herb": "ものまねハーブ",
    "punching glove": "パンチグローブ",
    "fairy feather": "ようせいのハネ",
    "garchompite": "ガブリアスナイト",
    "garchompite z": "ガブリアスナイトZ",
    "lucarionite": "ルカリオナイト",
    "lucarionite z": "ルカリオナイトZ",
    "absolite": "アブソルナイト",
    "absolite z": "アブソルナイトZ",
    "raichunite x": "ライチュウナイトX",
    "raichunite y": "ライチュウナイトY",
    "dragoninite": "カイリュナイト",
    "meganiumite": "メガニウムナイト",
    "feraligite": "オーダイルナイト",
    "skarmorite": "エアームドナイト",
    "staraptorite": "ムクホークナイト",
    "scolipite": "ペンドラーナイト",
    "chandelurite": "シャンデラナイト",
    "golurkite": "ゴルーグナイト",
    "chesnaughtite": "ブリガロンナイト",
    "delphoxite": "マフォクシナイト",
    "greninjite": "ゲッコウガナイト",
    "pyroarite": "カエンジシナイト",
    "floettite": "フラエッテナイト",
    "meowsticite": "ニャオニクスナイト",
    "malamarite": "カラマネロナイト",
    "barbaracite": "ガメノデスナイト",
    "dragalgite": "ドラミドロナイト",
    "hawluchanite": "ルチャブルナイト",
    "crabominite": "ケケンカニナイト",
    "golisopite": "グソクムシャナイト",
    "drampanite": "ジジーロンナイト",
    "falinksite": "タイレーツナイト",
    "scovillainite": "スコヴィラナイト",
    "glimmorite": "キラフロルナイト",
    "baxcalibrite": "セグレイブナイト",
    "clefableite": "ピクシーナイト",
    "victreebelite": "ウツボットナイト",
    "starmite": "スターミナイト",
    "chimechite": "チリーンナイト",
    "froslassite": "ユキメノコナイト",
    "emboarite": "エンブオーナイト",
    "excadrillite": "ドリュウズナイト",
    "scraftinite": "ズルズキンナイト",
    "eelektrossite": "シビルドンナイト",
}

FORM_SUFFIX_JA = {
    "alola": "アローラ",
    "galar": "ガラル",
    "hisui": "ヒスイ",
    "paldea": "パルデア",
    "wash": "ウォッシュ",
    "heat": "ヒート",
    "mow": "カット",
    "frost": "フロスト",
    "fan": "スピン",
    "f": "メス",
    "m": "オス",
    "midnight": "まよなか",
    "dusk": "たそがれ",
    "low-key": "ロー",
    "bloodmoon": "アカツキ",
}


def normalize_en_key(text: str) -> str:
    return re.sub(r"[^a-z0-9]+", "", text.strip().lower())


def fetch_bytes(url: str, timeout: float = 20.0) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read()


def fetch_json(url: str, timeout: float = 20.0) -> Any:
    return json.loads(fetch_bytes(url, timeout=timeout).decode("utf-8"))


def load_pokeapi_en_to_ja(cache_dir: Path, refresh_cache: bool = False) -> dict[str, dict[str, str]]:
    cache_dir.mkdir(parents=True, exist_ok=True)
    result: dict[str, dict[str, str]] = {}

    for kind, filename in POKEAPI_FILES.items():
        local_path = cache_dir / filename
        if refresh_cache or not local_path.exists():
            url = f"{POKEAPI_CSV_BASE}/{filename}"
            print(f"[Cache] ダウンロード中: {filename} ...")
            data = fetch_bytes(url)
            local_path.write_bytes(data)

        id_to_en: dict[str, str] = {}
        id_to_ja_hrkt: dict[str, str] = {}
        id_to_ja: dict[str, str] = {}

        with local_path.open("r", encoding="utf-8", newline="") as f:
            reader = csv.reader(f)
            header = next(reader, None)
            if not header:
                result[kind] = {}
                continue
            for row in reader:
                if len(row) < 3:
                    continue
                entity_id, lang_id, name = row[0], row[1], row[2].strip()
                if lang_id == "9":
                    id_to_en[entity_id] = name
                elif lang_id == "1":
                    id_to_ja_hrkt[entity_id] = name
                elif lang_id == "11":
                    id_to_ja[entity_id] = name

        mapping: dict[str, str] = {}
        for entity_id, en_name in id_to_en.items():
            ja_name = id_to_ja_hrkt.get(entity_id) or id_to_ja.get(entity_id)
            if ja_name:
                mapping[normalize_en_key(en_name)] = ja_name

        if kind == "items":
            for en_k, ja_v in EXTRA_ITEM_JA.items():
                mapping[normalize_en_key(en_k)] = ja_v

        result[kind] = mapping

    return result


def load_master_pokemon_ids(db_path: Path | None) -> dict[str, int]:
    if db_path is None or not db_path.exists():
        print("[Info] pokemon_master.db が見つからないため、pokemonId は null（名前照合）で出力します。")
        return {}

    name_to_id: dict[str, int] = {}
    try:
        conn = sqlite3.connect(str(db_path))
        cur = conn.cursor()
        tables = [r[0] for r in cur.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()]
        target_table = next((t for t in tables if t.lower() in ("pokemon", "pokemons")), None)
        if not target_table:
            conn.close()
            return {}

        cols = [r[1] for r in cur.execute(f"PRAGMA table_info({target_table})").fetchall()]
        id_col = next((c for c in cols if c.lower() in ("pokemon_id", "pokemonid", "id")), None)
        name_col = next((c for c in cols if c.lower() in ("pokemon_name", "pokemonname", "name")), None)
        if not id_col or not name_col:
            conn.close()
            return {}

        for pid, pname in cur.execute(f"SELECT {id_col}, {name_col} FROM {target_table}").fetchall():
            if pid is not None and pname:
                name_to_id[str(pname).strip()] = int(pid)
        conn.close()
        print(f"[Info] pokemon_master.db から {len(name_to_id)} 件のポケモンIDを読み込みました。")
    except Exception as e:
        print(f"[Warn] pokemon_master.db 読み込みスキップ ({e})")

    return name_to_id


def translate_pokemon_name(en_name: str, species_map: dict[str, str]) -> str:
    raw = en_name.strip()
    exact = species_map.get(normalize_en_key(raw))
    if exact:
        return exact

    parts = raw.split("-")
    if len(parts) >= 2:
        base_ja = species_map.get(normalize_en_key(parts[0]))
        if base_ja:
            suffix_key = "-".join(parts[1:]).lower()
            if parts[0].lower() == "rotom" and suffix_key in FORM_SUFFIX_JA:
                return f"{FORM_SUFFIX_JA[suffix_key]}ロトム"
            suffix_ja = FORM_SUFFIX_JA.get(suffix_key)
            if suffix_ja and suffix_ja in ("アローラ", "ガラル", "ヒスイ", "パルデア"):
                return f"{base_ja}({suffix_ja})"
            return base_ja

    return raw


def translate_item_name(
    en_item: str,
    item_map: dict[str, str],
    species_ja: str | None = None,
) -> str:
    key = normalize_en_key(en_item)
    if key in item_map:
        return item_map[key]

    low = en_item.strip().lower()
    m = re.match(r"^[a-z]+ite(?:\s+([xyz]))?$", low)
    if m and species_ja:
        base_clean = species_ja.split("(")[0]
        variant = (m.group(1) or "").upper()
        return f"{base_clean}ナイト{variant}"

    return en_item.strip()


def points_to_ev_set(raw_points: dict[str, int]) -> dict[str, int]:
    evs: dict[str, int] = {}
    for k in ("hp", "atk", "def", "spa", "spd", "spe"):
        p = int(raw_points.get(k, 0) or 0)
        evs[k] = 0 if p <= 0 else min(252, 4 + (p - 1) * 8)

    total = sum(evs.values())
    if total > 510:
        excess = total - 510
        nonzero_keys = sorted((k for k, v in evs.items() if v > 0), key=lambda k: evs[k])
        for k in nonzero_keys:
            if excess <= 0:
                break
            cut = min(evs[k], ((excess + 3) // 4) * 4)
            evs[k] -= cut
            excess -= cut
    return evs


def infer_spread_label(evs: dict[str, int], nature_name_en: str | None) -> str:
    stat_pairs = [
        ("H", evs["hp"]),
        ("A", evs["atk"]),
        ("B", evs["def"]),
        ("C", evs["spa"]),
        ("D", evs["spd"]),
        ("S", evs["spe"]),
    ]
    top_stats = [label for label, val in sorted(stat_pairs, key=lambda x: -x[1]) if val >= 100][:2]
    axis = "".join(top_stats) if top_stats else "調整"
    nat_ja = NATURE_JA_MAP.get((nature_name_en or "").strip().lower(), "")
    return f"{axis}({nat_ja})" if nat_ja else axis


def pick_best_nature_for_spread(
    evs: dict[str, int],
    alignments: list[dict[str, Any]],
) -> tuple[str, str, str]:
    if not alignments:
        return ("", "", "")

    is_physical = evs["atk"] > evs["spa"] + 40
    is_special = evs["spa"] > evs["atk"] + 40
    is_fast = evs["spe"] >= 140

    def score_alignment(al: dict[str, Any]) -> float:
        up = STAT_NAME_TO_CODE.get(str(al.get("stat_up", "")).strip().lower(), "")
        down = STAT_NAME_TO_CODE.get(str(al.get("stat_down", "")).strip().lower(), "")
        pct = float(al.get("percentage_value") or 0.0)
        weight = 1.0
        if is_physical and down == "ATK":
            weight *= 0.05
        if is_special and down == "SPA":
            weight *= 0.05
        if is_physical and up == "SPA":
            weight *= 0.1
        if is_special and up == "ATK":
            weight *= 0.1
        if is_fast and down == "SPE":
            weight *= 0.1
        if not is_fast and up == "SPE":
            weight *= 0.4
        return pct * weight

    best = max(alignments, key=score_alignment)
    name_en = str(best.get("name", "")).strip()
    up_code = STAT_NAME_TO_CODE.get(str(best.get("stat_up", "")).strip().lower(), "")
    down_code = STAT_NAME_TO_CODE.get(str(best.get("stat_down", "")).strip().lower(), "")
    return (name_en, up_code, down_code)


def fetch_pokedb_ranked_stats(
    season: int | None,
    rule: str = "single",
) -> tuple[int | None, dict[str, Counter], dict[str, Counter], Counter]:
    """
    champs.pokedb.tokyo 公式オープンデータ JSON から以下を集計する:
    - item_counts[ポケモン名][持ち物]
    - teammate_counts[ポケモン名][相方ポケモン名]
    - team_appearances[ポケモン名] (上位構築での採用回数)
    """
    seasons_to_try = [season] if season is not None else list(range(12, 0, -1))
    data = None
    found_season = None

    for s in seasons_to_try:
        url = f"{POKEDB_OPENDATA_BASE}/s{s}_{rule}_ranked_teams.json"
        try:
            data = fetch_json(url, timeout=15.0)
            found_season = s
            print(f"[PokeDB] 公式オープンデータ取得成功: シーズンM-{s} ({len(data.get('teams', []))} 構築)")
            break
        except urllib.error.HTTPError as e:
            if e.code == 404 and season is None:
                continue
            print(f"[Warn] PokeDB取得スキップ (s{s}): HTTP {e.code}")
            break
        except Exception as e:
            print(f"[Warn] PokeDB取得スキップ (s{s}): {e}")
            break

    item_counts: dict[str, Counter] = defaultdict(Counter)
    teammate_counts: dict[str, Counter] = defaultdict(Counter)
    team_appearances: Counter = Counter()

    if not data:
        return None, item_counts, teammate_counts, team_appearances

    def normalize_pokedb_name(member: dict[str, Any]) -> str:
        poke_name = str(member.get("pokemon", "")).strip()
        form_name = str(member.get("form", "")).strip()
        if form_name and "ロトム" in form_name:
            return form_name
        if poke_name.startswith("メガ") and len(poke_name) > 2:
            return poke_name[2:]
        return poke_name

    for entry in data.get("teams", []):
        members = entry.get("team", [])
        team_names: list[str] = []
        for member in members:
            norm_name = normalize_pokedb_name(member)
            item_name = str(member.get("item", "")).strip()
            if not norm_name:
                continue
            team_names.append(norm_name)
            if item_name:
                item_counts[norm_name][item_name] += 1

        unique_names = list(dict.fromkeys(team_names))
        for p_name in unique_names:
            team_appearances[p_name] += 1
            for mate in unique_names:
                if mate != p_name:
                    teammate_counts[p_name][mate] += 1

    return found_season, item_counts, teammate_counts, team_appearances


def build_meta_priors(
    format_name: str,
    top_n: int,
    full_top_n: int,
    delay_sec: float,
    pokedb_season: int | None,
    db_path: Path | None,
    cache_dir: Path,
    refresh_cache: bool,
) -> list[dict[str, Any]]:
    en_to_ja = load_pokeapi_en_to_ja(cache_dir, refresh_cache=refresh_cache)
    master_ids = load_master_pokemon_ids(db_path)

    pokedb_rule = "single" if format_name.lower() == "singles" else "double"
    _, pokedb_items, pokedb_mates, pokedb_appearances = fetch_pokedb_ranked_stats(
        pokedb_season,
        rule=pokedb_rule,
    )

    rankings_url = f"{CHAMPIONS_API_BASE}/rankings?format={format_name}"
    print(f"[CBD] ランキング取得中: {rankings_url}")
    rankings_res = fetch_json(rankings_url)
    rankings = rankings_res.get("rankings", [])
    if top_n > 0:
        rankings = rankings[:top_n]
    print(
        f"[CBD] 対象ポケモン数: {len(rankings)} 体 "
        f"(全データ取得: 上位{full_top_n}位まで / 31位以降は各項目Top10 / シーズン: {rankings_res.get('season', 'Current')})"
    )

    records: list[dict[str, Any]] = []
    seen_names: set[str] = set()

    for idx, entry in enumerate(rankings, start=1):
        showdown_id = str(entry.get("showdownId", "")).strip()
        en_name = str(entry.get("battleName") or entry.get("name") or showdown_id).strip()
        rank = int(entry.get("position") or idx)
        if not showdown_id:
            continue

        battle_url = f"{CHAMPIONS_API_BASE}/battle/{format_name}/{showdown_id}"
        try:
            battle_data = fetch_json(battle_url)
        except Exception as e:
            print(f"  [{idx}/{len(rankings)}] スキップ ({showdown_id}): {e}")
            time.sleep(delay_sec)
            continue

        rows = battle_data.get("rows", [])
        ja_pokemon = translate_pokemon_name(en_name, en_to_ja["species"])
        if ja_pokemon in seen_names:
            time.sleep(delay_sec)
            continue
        seen_names.add(ja_pokemon)

        pokemon_id = master_ids.get(ja_pokemon)
        if pokemon_id is None and "(" in ja_pokemon:
            pokemon_id = master_ids.get(ja_pokemon.split("(")[0])

        is_full_tier = rank <= full_top_n

        moves_rows = sorted(
            (r for r in rows if r.get("category") == "move"),
            key=lambda r: float(r.get("percentage_value") or 0.0),
            reverse=True,
        )
        items_rows = sorted(
            (r for r in rows if r.get("category") == "held_item"),
            key=lambda r: float(r.get("percentage_value") or 0.0),
            reverse=True,
        )
        abilities_rows = sorted(
            (r for r in rows if r.get("category") == "ability"),
            key=lambda r: float(r.get("percentage_value") or 0.0),
            reverse=True,
        )
        alignment_rows = sorted(
            (r for r in rows if r.get("category") == "stat_alignment"),
            key=lambda r: float(r.get("percentage_value") or 0.0),
            reverse=True,
        )
        spread_rows = sorted(
            (r for r in rows if r.get("category") == "stat_points"),
            key=lambda r: float(r.get("percentage_value") or 0.0),
            reverse=True,
        )
        teammate_rows = sorted(
            (r for r in rows if r.get("category") == "teammate"),
            key=lambda r: int(r.get("rank") or 999),
        )

        # 技（上位30位までは全件、31位以降は上位10件、いずれも採用率%を保持）
        move_limit = None if is_full_tier else 10
        top_moves: list[str] = []
        move_rates: dict[str, float] = {}
        for r in moves_rows:
            en_m = str(r.get("name", "")).strip()
            ja_m = en_to_ja["moves"].get(normalize_en_key(en_m))
            if ja_m and ja_m not in top_moves:
                top_moves.append(ja_m)
                move_rates[ja_m] = round(float(r.get("percentage_value") or 0.0), 1)
            if move_limit is not None and len(top_moves) >= move_limit:
                break

        # 持ち物（上位30位までは全件、31位以降は上位10件、採用率%を保持）
        item_limit = None if is_full_tier else 10
        top_items: list[str] = []
        item_rates: dict[str, float] = {}
        for r in items_rows:
            en_i = str(r.get("name", "")).strip()
            ja_i = translate_item_name(en_i, en_to_ja["items"], species_ja=ja_pokemon)
            if ja_i and ja_i not in top_items:
                top_items.append(ja_i)
                item_rates[ja_i] = round(float(r.get("percentage_value") or 0.0), 1)
            if item_limit is not None and len(top_items) >= item_limit:
                break
        if ja_pokemon in pokedb_items:
            pokedb_list = pokedb_items[ja_pokemon].most_common(None if is_full_tier else 10)
            for ja_i, _ in pokedb_list:
                if ja_i not in top_items:
                    top_items.append(ja_i)
                if item_limit is not None and len(top_items) >= item_limit:
                    break

        # 特性（上位30位までは全件、31位以降は上位10件、採用率%を保持）
        ability_limit = None if is_full_tier else 10
        top_abilities: list[str] = []
        ability_rates: dict[str, float] = {}
        for r in abilities_rows:
            en_a = str(r.get("name", "")).strip()
            ja_a = en_to_ja["abilities"].get(normalize_en_key(en_a))
            if ja_a and ja_a not in top_abilities:
                top_abilities.append(ja_a)
                ability_rates[ja_a] = round(float(r.get("percentage_value") or 0.0), 1)
            if ability_limit is not None and len(top_abilities) >= ability_limit:
                break

        # 性格（上位30位までは全件、31位以降は上位10件、いずれも採用率%を保持）
        nature_limit = None if is_full_tier else 10
        top_natures: list[str] = []
        nature_rates: dict[str, float] = {}
        for r in alignment_rows:
            en_n = str(r.get("name", "")).strip().lower()
            ja_n = NATURE_JA_MAP.get(en_n)
            if ja_n and ja_n not in top_natures:
                top_natures.append(ja_n)
                nature_rates[ja_n] = round(float(r.get("percentage_value") or 0.0), 1)
            if nature_limit is not None and len(top_natures) >= nature_limit:
                break

        # 配分（上位30位までは全件、31位以降は上位10件）
        target_spreads = spread_rows if is_full_tier else spread_rows[:10]
        spreads: list[dict[str, Any]] = []
        for r in target_spreads:
            evs = points_to_ev_set(
                {
                    "hp": int(r.get("hp_points") or 0),
                    "atk": int(r.get("attack_points") or 0),
                    "def": int(r.get("defense_points") or 0),
                    "spa": int(r.get("sp_atk_points") or 0),
                    "spd": int(r.get("sp_def_points") or 0),
                    "spe": int(r.get("speed_points") or 0),
                }
            )
            nat_en, up_code, down_code = pick_best_nature_for_spread(evs, alignment_rows)
            spreads.append(
                {
                    "label": infer_spread_label(evs, nat_en),
                    "usageRate": round(float(r.get("percentage_value") or 0.0), 1),
                    "ev": evs,
                    "natureUp": up_code,
                    "natureDown": down_code,
                }
            )

        # 一緒に採用されているポケモン（CBD順位 ＋ PokeDB上位構築の同時採用率%、31位以降も上位10件）
        mate_limit = None if is_full_tier else 10
        top_teammates: list[str] = []
        teammate_rates: dict[str, float] = {}
        appear_total = pokedb_appearances.get(ja_pokemon, 0)
        pokedb_mate_counter = pokedb_mates.get(ja_pokemon, Counter())

        for r in teammate_rows:
            en_t = str(r.get("name", "")).strip()
            ja_t = translate_pokemon_name(en_t, en_to_ja["species"])
            if ja_t and ja_t != ja_pokemon and ja_t not in top_teammates:
                top_teammates.append(ja_t)
                pct_val = r.get("percentage_value")
                if pct_val is not None:
                    teammate_rates[ja_t] = round(float(pct_val), 1)
                elif appear_total > 0 and pokedb_mate_counter.get(ja_t, 0) > 0:
                    teammate_rates[ja_t] = round(pokedb_mate_counter[ja_t] * 100.0 / appear_total, 1)
            if mate_limit is not None and len(top_teammates) >= mate_limit:
                break

        if appear_total > 0:
            for mate_ja, cnt in pokedb_mate_counter.most_common(10):
                if mate_ja == ja_pokemon:
                    continue
                if mate_ja not in top_teammates:
                    if mate_limit is None or len(top_teammates) < mate_limit:
                        top_teammates.append(mate_ja)
                if mate_ja in top_teammates and mate_ja not in teammate_rates:
                    teammate_rates[mate_ja] = round(cnt * 100.0 / appear_total, 1)

        records.append(
            {
                "rank": rank,
                "pokemonId": pokemon_id,
                "pokemonName": ja_pokemon,
                "topMoves": top_moves,
                "moveRates": move_rates,
                "topItems": top_items,
                "itemRates": item_rates,
                "topAbilities": top_abilities,
                "abilityRates": ability_rates,
                "topNatures": top_natures,
                "natureRates": nature_rates,
                "topTeammates": top_teammates,
                "teammateRates": teammate_rates,
                "spreads": spreads,
            }
        )

        if idx % 10 == 0 or idx == len(rankings):
            tier_tag = "全件" if is_full_tier else "Top10"
            print(
                f"  進捗: {idx}/{len(rankings)} "
                f"(#{rank} {ja_pokemon} [{tier_tag}]: 技{len(top_moves)} / 道具{len(top_items)} / 相方{len(top_teammates)})"
            )
        time.sleep(delay_sec)

    # CBDランキング外でもPokeDB上位構築に載っていれば持ち物・相方ヒントを追加
    for ja_name, counter in pokedb_items.items():
        if ja_name in seen_names:
            continue
        appear_total = pokedb_appearances.get(ja_name, 0)
        mate_counter = pokedb_mates.get(ja_name, Counter())
        mates = [m for m, _ in mate_counter.most_common(10) if m != ja_name]
        mate_rates = {
            m: round(mate_counter[m] * 100.0 / appear_total, 1)
            for m in mates
            if appear_total > 0
        }
        records.append(
            {
                "rank": None,
                "pokemonId": master_ids.get(ja_name),
                "pokemonName": ja_name,
                "topMoves": [],
                "moveRates": {},
                "topItems": [item for item, _ in counter.most_common(10)],
                "itemRates": {},
                "topAbilities": [],
                "abilityRates": {},
                "topTeammates": mates,
                "teammateRates": mate_rates,
                "spreads": [],
            }
        )

    return records


def main() -> int:
    parser = argparse.ArgumentParser(
        description="championsbattledata.com + champs.pokedb.tokyo から assets/meta_priors.json を生成します。"
    )
    parser.add_argument("--format", default="Singles", choices=["Singles", "Doubles"], help="対象ルール (既定: Singles)")
    parser.add_argument("--top-n", type=int, default=0, help="上位何体を取得するか (0で全件, 既定: 0)")
    parser.add_argument(
        "--full-top-n",
        type=int,
        default=30,
        help="上位何位まで技・持ち物・特性・配分・相方を全件取り込むか (既定: 30)",
    )
    parser.add_argument("--delay", type=float, default=0.30, help="APIリクエスト間の待機秒数 (既定: 0.30)")
    parser.add_argument("--pokedb-season", type=int, default=None, help="PokeDBオープンデータのシーズン番号 (省略時は自動検出)")
    parser.add_argument(
        "--db",
        default="app/src/main/assets/databases/pokemon_master.db",
        help="pokemon_master.db のパス (存在すれば pokemonId を自動紐付け)",
    )
    parser.add_argument(
        "--out",
        default="app/src/main/assets/meta_priors.json",
        help="出力先 JSON パス",
    )
    parser.add_argument("--cache-dir", default=".cache/pokeapi", help="PokeAPI CSVキャッシュ保存先")
    parser.add_argument("--refresh-cache", action="store_true", help="英日変換CSVキャッシュを再取得する")
    args = parser.parse_args()

    records = build_meta_priors(
        format_name=args.format,
        top_n=args.top_n,
        full_top_n=max(0, args.full_top_n),
        delay_sec=max(0.15, args.delay),
        pokedb_season=args.pokedb_season,
        db_path=Path(args.db) if args.db else None,
        cache_dir=Path(args.cache_dir),
        refresh_cache=args.refresh_cache,
    )

    out_path = Path(args.out)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(records, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\n完了: {len(records)} 件を {out_path} に出力しました。")
    return 0


if __name__ == "__main__":
    sys.exit(main())