import argparse
import ctypes
import itertools
import json
import math
import os
import random
import sqlite3
import subprocess
import sys
import time
import unicodedata
from concurrent.futures import ProcessPoolExecutor, as_completed
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Dict, List, Optional, Set, Tuple

import abilities as ab


# =============================================================================
# Windows スリープ防止・文字列正規化ユーティリティ
# =============================================================================
def set_prevent_sleep(enable: bool) -> None:
    if sys.platform != "win32":
        return
    try:
        es_continuous = 0x80000000
        es_system_required = 0x00000001
        flags = (es_continuous | es_system_required) if enable else es_continuous
        ctypes.windll.kernel32.SetThreadExecutionState(flags)
    except Exception:
        pass


def norm_name(raw: str) -> str:
    return (
        unicodedata.normalize("NFKC", raw.strip())
        .replace(" ", "")
        .replace("のすがた", "")
        .replace("フォルム", "")
        .lower()
    )


def species_key(name: str) -> str:
    """フォルム違いやリージョンフォームを同一種族として扱うための正規化キー"""
    s = unicodedata.normalize("NFKC", name.strip())
    s = s.split("(")[0].split("（")[0].strip()
    for prefix in ("メガ", "アローラ", "ガラル", "ヒスイ", "パルデア"):
        if s.startswith(prefix) and len(s) > len(prefix) + 1:
            s = s[len(prefix):]
    for suffix in ("X", "Y", "x", "y"):
        if s.endswith(suffix) and len(s) > 2:
            s = s[:-1]
    return norm_name(s)


def ev_to_champions_pts(val: int) -> int:
    if val <= 0:
        return 0
    if val <= 32:
        return val
    return min(32, max(0, int(round(val * 32.0 / 252.0))))


# =============================================================================
# マスタデータ定義・読み込み
# =============================================================================
@dataclass(frozen=True)
class PokemonMaster:
    pokemon_id: int
    name: str
    type1_id: int
    type2_id: Optional[int]
    ability1_id: Optional[int]
    base_hp: int
    base_atk: int
    base_def: int
    base_spa: int
    base_spd: int
    base_spe: int
    weight_kg: float
    implemented: bool


@dataclass(frozen=True)
class MoveMaster:
    move_id: int
    name: str
    type_id: int
    category: str
    power: int
    accuracy: int
    priority: int
    effect_code: str


@dataclass
class MasterDB:
    pokemon_by_id: Dict[int, PokemonMaster]
    pokemon_by_norm: Dict[str, PokemonMaster]
    move_by_id: Dict[int, MoveMaster]
    move_by_norm: Dict[str, MoveMaster]
    ability_name_by_id: Dict[int, str]
    type_chart: Dict[Tuple[int, int], float]
    type_id_by_name: Dict[str, int]
    pokemon_moves: Dict[int, List[int]]
    mega_by_base: Dict[int, List[Tuple[str, int]]]
    mega_by_base_item: Dict[Tuple[int, str], int]


def load_master_db(db_path: Path) -> MasterDB:
    conn = sqlite3.connect(str(db_path))
    conn.row_factory = sqlite3.Row
    cur = conn.cursor()

    pokemon_by_id: Dict[int, PokemonMaster] = {}
    pokemon_by_norm: Dict[str, PokemonMaster] = {}
    for row in cur.execute("SELECT * FROM pokemon"):
        p = PokemonMaster(
            pokemon_id=int(row["pokemon_id"]),
            name=str(row["pokemon_name"]),
            type1_id=int(row["type1_id"]),
            type2_id=int(row["type2_id"]) if row["type2_id"] is not None else None,
            ability1_id=int(row["ability1_id"]) if row["ability1_id"] is not None else None,
            base_hp=int(row["base_hp"]),
            base_atk=int(row["base_atk"]),
            base_def=int(row["base_def"]),
            base_spa=int(row["base_spa"]),
            base_spd=int(row["base_spd"]),
            base_spe=int(row["base_spe"]),
            weight_kg=float(row["weight_kg"] or 50.0),
            implemented=bool(row["implemented"]),
        )
        pokemon_by_id[p.pokemon_id] = p
        pokemon_by_norm[norm_name(p.name)] = p
        base_only = p.name.split("(")[0].split("（")[0].strip()
        if base_only and norm_name(base_only) not in pokemon_by_norm and not p.name.startswith("メガ"):
            pokemon_by_norm[norm_name(base_only)] = p

    move_by_id: Dict[int, MoveMaster] = {}
    move_by_norm: Dict[str, MoveMaster] = {}
    for row in cur.execute("SELECT * FROM moves"):
        m = MoveMaster(
            move_id=int(row["move_id"]),
            name=str(row["move_name"]),
            type_id=int(row["type_id"]),
            category=str(row["category"] or ""),
            power=int(row["power"]) if row["power"] is not None else 0,
            accuracy=int(row["accuracy"]) if row["accuracy"] is not None else 100,
            priority=int(row["priority"]) if row["priority"] is not None else 0,
            effect_code=str(row["effect_code"] or "NONE"),
        )
        move_by_id[m.move_id] = m
        move_by_norm[norm_name(m.name)] = m

    ability_name_by_id: Dict[int, str] = {}
    for row in cur.execute("SELECT ability_id, ability_name FROM abilities"):
        ability_name_by_id[int(row["ability_id"])] = str(row["ability_name"])

    type_chart: Dict[Tuple[int, int], float] = {}
    for row in cur.execute("SELECT * FROM type_chart"):
        type_chart[(int(row[0]), int(row[1]))] = float(row[2])

    type_id_by_name: Dict[str, int] = {}
    try:
        for row in cur.execute("SELECT type_id, type_name FROM types"):
            type_id_by_name[str(row["type_name"]).strip()] = int(row["type_id"])
    except sqlite3.OperationalError:
        pass
    fallback_moves = {
        "ノーマル": "たいあたり", "ほのお": "かえんほうしゃ", "みず": "なみのり",
        "でんき": "10まんボルト", "くさ": "エナジーボール", "こおり": "れいとうビーム",
        "かくとう": "インファイト", "どく": "ヘドロばくだん", "じめん": "じしん",
        "ひこう": "エアスラッシュ", "エスパー": "サイコキネシス", "むし": "むしのさざめき",
        "いわ": "ステルスロック", "ゴースト": "シャドーボール", "ドラゴン": "りゅうせいぐん",
        "あく": "あくのはどう", "はがね": "ラスターカノン", "フェアリー": "ムーンフォース",
    }
    for tname, mname in fallback_moves.items():
        if tname not in type_id_by_name:
            mv = move_by_norm.get(norm_name(mname))
            if mv:
                type_id_by_name[tname] = mv.type_id

    pokemon_moves: Dict[int, List[int]] = {}
    for row in cur.execute("SELECT pokemon_id, move_id FROM pokemon_moves"):
        pokemon_moves.setdefault(int(row["pokemon_id"]), []).append(int(row["move_id"]))

    mega_by_base: Dict[int, List[Tuple[str, int]]] = {}
    mega_by_base_item: Dict[Tuple[int, str], int] = {}
    try:
        q = """
        SELECT me.base_pokemon_id, i.item_name, me.mega_pokemon_id
        FROM mega_evolutions me
        INNER JOIN items i ON i.item_id = me.item_id
        """
        for row in cur.execute(q):
            b_id = int(row["base_pokemon_id"])
            item_name = str(row["item_name"])
            m_id = int(row["mega_pokemon_id"])
            mega_by_base.setdefault(b_id, []).append((item_name, m_id))
            mega_by_base_item[(b_id, item_name)] = m_id
    except sqlite3.OperationalError:
        pass

    conn.close()
    return MasterDB(
        pokemon_by_id=pokemon_by_id,
        pokemon_by_norm=pokemon_by_norm,
        move_by_id=move_by_id,
        move_by_norm=move_by_norm,
        ability_name_by_id=ability_name_by_id,
        type_chart=type_chart,
        type_id_by_name=type_id_by_name,
        pokemon_moves=pokemon_moves,
        mega_by_base=mega_by_base,
        mega_by_base_item=mega_by_base_item,
    )


# =============================================================================
# バトル定数・構築ルール定数・技カテゴリ定義
# =============================================================================
MEGA_COUNT_WEIGHTS: List[Tuple[int, float]] = [
    (0, 5.0),
    (1, 20.0),
    (2, 70.0),
    (3, 4.0),
    (4, 1.0),
]

TYPE_OVERLAP_ALLOW_PROB: Dict[int, float] = {
    0: 1.00,
    1: 1.00,
    2: 0.80,
    3: 0.60,
    4: 0.40,
    5: 0.20,
    6: 0.00,
}

OFFENSIVE_ITEMS = [
    "きあいのタスキ", "いのちのたま", "こだわりスカーフ",
    "こだわりハチマキ", "こだわりメガネ", "とつげきチョッキ",
    "ラムのみ", "じゃくてんほけん", "たつじんのおび", "ふうせん",
    "いかさまダイス", "クリアチャーム", "ブーストエナジー",
]
DEFENSIVE_ITEMS = [
    "たべのこし", "オボンのみ", "ゴツゴツメット",
    "とつげきチョッキ", "あつぞこブーツ", "メンタルハーブ",
    "レッドカード", "だっしゅつボタン", "ラムのみ", "ふうせん",
    "おんみつマント", "ひかりのねんど",
]
COMPETITIVE_ITEMS = list(dict.fromkeys(OFFENSIVE_ITEMS + DEFENSIVE_ITEMS + [
    "きあいのハチマキ", "しろいハーブ", "パワフルハーブ", "くろいヘドロ",
    "パンチグローブ", "ようせいのハネ",
]))

HEAL_MOVES = {
    "じこさいせい", "はねやすめ", "なまける", "つきのひかり", "あさのひざし",
    "こうごうせい", "ミルクのみ", "タマゴうみ", "かいふくしれい", "すなあつめ",
    "ねがいごと", "ちからをすいとる",
}
PROTECT_MOVES = {"まもる", "みきり", "ニードルガード", "キングシールド", "トーチカ", "ブロッキング"}
BURN_MOVES = {"おにび"}
PARA_MOVES = {"でんじは", "へびにらみ", "しびれごな"}
TOXIC_MOVES = {"どくどく"}
PIVOT_MOVES = {"とんぼがえり", "ボルトチェンジ", "クイックターン", "すてゼリフ"}
PHAZE_MOVES = {"ふきとばし", "ほえる", "ドラゴンテール", "ともえなげ"}
HAZARD_MOVES = {"ステルスロック", "まきびし", "どくびし"}
SCREEN_MOVES = {"リフレクター", "ひかりのかべ", "オーロラベール", "おいかぜ"}
WEATHER_MOVES = {"にほんばれ": "sun", "あまごい": "rain", "すなあらし": "sand", "ゆきげしき": "snow"}
TERRAIN_MOVES = {
    "エレキフィールド": "electric", "グラスフィールド": "grassy",
    "サイコフィールド": "psychic", "ミストフィールド": "misty",
}
TRICK_MOVES = {"トリック", "すりかえ"}

RECOIL_RATIO: Dict[str, float] = {
    "すてみタックル": 0.33, "ブレイブバード": 0.33, "フレアドライブ": 0.33,
    "ウッドハンマー": 0.33, "ウェーブタスク": 0.33, "ボルテッカー": 0.33,
    "もろはのずつき": 0.50, "ワイルドボルト": 0.25, "とっしん": 0.25,
    "じごくぐるま": 0.25, "アフロブレイク": 0.25,
}
SECONDARY_STATUS_MOVES: Dict[str, Tuple[str, float]] = {
    "ねっとう": ("やけど", 0.30), "ふんえん": ("やけど", 0.30), "かえんほうしゃ": ("やけど", 0.10),
    "だいもんじ": ("やけど", 0.10), "フレアドライブ": ("やけど", 0.10), "おにび": ("やけど", 1.00),
    "ほうでん": ("まひ", 0.30), "10まんボルト": ("まひ", 0.10), "かみなり": ("まひ", 0.30),
    "のしかかり": ("まひ", 0.30), "ほっぺすりすり": ("まひ", 1.00), "つららおとし": ("ひるみ", 0.30),
    "アイアンヘッド": ("ひるみ", 0.30), "いわなだれ": ("ひるみ", 0.30), "エアスラッシュ": ("ひるみ", 0.30),
    "あくのはどう": ("ひるみ", 0.20), "ねこだまし": ("ひるみ", 1.00), "ヘドロばくだん": ("どく", 0.30),
    "ダストシュート": ("どく", 0.30), "どくづき": ("どく", 0.30),
}
SECONDARY_DROP_MOVES: Dict[str, Tuple[str, int, float]] = {
    "シャドーボール": ("spd", -1, 0.20), "ムーンフォース": ("spa", -1, 0.30),
    "エナジーボール": ("spd", -1, 0.10), "サイコキネシス": ("spd", -1, 0.10),
    "がんせきふうじ": ("spe", -1, 1.00), "こごえるかぜ": ("spe", -1, 1.00),
    "じならし": ("spe", -1, 1.00), "バークアウト": ("spa", -1, 1.00),
    "マジカルフレイム": ("spa", -1, 1.00), "アシッドボム": ("spd", -2, 1.00),
    "とびかかる": ("atk", -1, 1.00), "はいよるいちげき": ("spa", -1, 1.00),
}
SELF_DROP_MOVES: Dict[str, Dict[str, int]] = {
    "インファイト": {"def": -1, "spd": -1},
    "ぶちかまし": {"def": -1, "spd": -1},
    "りゅうせいぐん": {"spa": -2},
    "オーバーヒート": {"spa": -2},
    "リーフストーム": {"spa": -2},
    "ゴールドラッシュ": {"spa": -1},
    "ばかぢから": {"atk": -1, "def": -1},
    "アームハンマー": {"spe": -1},
    "スケイルショット": {"def": -1, "spe": 1},
}

BOOST_MOVES: Dict[str, Dict[str, int]] = {
    "つるぎのまい": {"atk": 2},
    "わるだくみ": {"spa": 2},
    "りゅうのまい": {"atk": 1, "spe": 1},
    "めいそう": {"spa": 1, "spd": 1},
    "ビルドアップ": {"atk": 1, "def": 1},
    "てっぺき": {"def": 2},
    "ドわすれ": {"spd": 2},
    "こうそくいどう": {"spe": 2},
    "ちょうのまい": {"spa": 1, "spd": 1, "spe": 1},
    "からをやぶる": {"atk": 2, "spa": 2, "spe": 2, "def": -1, "spd": -1},
    "のろい": {"atk": 1, "def": 1, "spe": -1},
    "つめとぎ": {"atk": 1},
    "コスモパワー": {"def": 1, "spd": 1},
}

USEFUL_STATUS_MOVES: Set[str] = (
    HEAL_MOVES
    | PROTECT_MOVES
    | BURN_MOVES
    | PARA_MOVES
    | TOXIC_MOVES
    | HAZARD_MOVES
    | SCREEN_MOVES
    | set(BOOST_MOVES.keys())
    | set(WEATHER_MOVES.keys())
    | set(TERRAIN_MOVES.keys())
    | {"あくび", "みがわり", "ちょうはつ", "アンコール", "トリックルーム", "きりばらい", "すてゼリフ", "ふきとばし", "ほえる"}
)

NATURE_TABLE: Dict[str, Tuple[Optional[str], Optional[str]]] = {
    "いじっぱり": ("atk", "spa"), "ようき": ("spe", "spa"),
    "ひかえめ": ("spa", "atk"), "おくびょう": ("spe", "atk"),
    "ずぶとい": ("def", "atk"), "わんぱく": ("def", "spa"),
    "おだやか": ("spd", "atk"), "しんちょう": ("spd", "spa"),
    "のんき": ("def", "spe"), "なまいき": ("spd", "spe"),
    "ゆうかん": ("atk", "spe"), "れいせい": ("spa", "spe"),
    "むじゃき": ("spe", "spd"), "せっかち": ("spe", "def"),
}


def parse_stat_code(code: Optional[str]) -> Optional[str]:
    if not code:
        return None
    c = code.strip().upper()
    return {
        "ATTACK": "atk", "ATK": "atk", "A": "atk",
        "DEFENSE": "def", "DEF": "def", "B": "def",
        "SP_ATTACK": "spa", "SPA": "spa", "C": "spa",
        "SP_DEFENSE": "spd", "SPD": "spd", "D": "spd",
        "SPEED": "spe", "SPE": "spe", "S": "spe",
    }.get(c)


def calc_stat(base: int, ev_pts: int, is_hp: bool, nat_mult: float = 1.0) -> int:
    if is_hp:
        return base + 75 + ev_pts
    return int((base + 20 + ev_pts) * nat_mult)


def rank_mult(rank: int) -> float:
    r = max(1, int(rank))
    return 1.0 / (1.0 + 0.03 * (r - 1))
    return 2.0 / (2.0 - rank)


def clamp_rank(val: int) -> int:
    return max(-6, min(6, val))


def tid(db: MasterDB, name: str) -> int:
    return db.type_id_by_name.get(name, -1)


def is_grounded(db: MasterDB, p: "SimPokemon") -> bool:
    return ab.is_grounded_ext(db, p)


def effective_item(p: "SimPokemon") -> Optional[str]:
    if p.ability == "ぶきよう":
        return None
    return p.item


def check_and_consume_lum_berry(p: "SimPokemon") -> None:
    if p.status is not None and effective_item(p) == "ラムのみ":
        p.status = None
        p.sleep_turns = 0
        p.toxic_counter = 0
        p.item = None


def check_and_consume_mental_herb(p: "SimPokemon") -> None:
    if (p.taunt_turns > 0 or p.encore_turns > 0) and effective_item(p) == "メンタルハーブ":
        p.taunt_turns = 0
        p.encore_turns = 0
        p.encore_move_id = None
        p.item = None


@dataclass
class FieldState:
    weather: Optional[str] = None
    weather_turns: int = 0
    terrain: Optional[str] = None
    terrain_turns: int = 0
    trick_room_turns: int = 0

    def clone(self) -> "FieldState":
        return FieldState(
            weather=self.weather,
            weather_turns=self.weather_turns,
            terrain=self.terrain,
            terrain_turns=self.terrain_turns,
            trick_room_turns=self.trick_room_turns,
        )


@dataclass
class SimPokemon:
    base_id: int
    master: PokemonMaster
    ability: str
    item: Optional[str]
    moves: List[MoveMaster]
    ev_hp: int
    ev_atk: int
    ev_def: int
    ev_spa: int
    ev_spd: int
    ev_spe: int
    nature_up: Optional[str] = None
    nature_down: Optional[str] = None
    max_hp: int = 0
    current_hp: int = 0
    atk_rank: int = 0
    def_rank: int = 0
    spa_rank: int = 0
    spd_rank: int = 0
    spe_rank: int = 0
    status: Optional[str] = None
    sleep_turns: int = 0
    toxic_counter: int = 0
    sub_hp: int = 0
    protect_streak: int = 0
    protected_this_turn: bool = False
    flinched_this_turn: bool = False
    yawn_turns: int = 0
    taunt_turns: int = 0
    encore_turns: int = 0
    encore_move_id: Optional[int] = None
    last_move_id: Optional[int] = None
    locked_move_id: Optional[int] = None
    charging_move_id: Optional[int] = None
    has_mega_evolved: bool = False
    disguise_broken: bool = False
    booster_used: bool = False

    def __post_init__(self) -> None:
        if self.max_hp == 0:
            self.max_hp = calc_stat(self.master.base_hp, self.ev_hp, True)
            self.current_hp = self.max_hp

    def nat_mult(self, stat_key: str) -> float:
        if self.nature_up == stat_key and self.nature_down != stat_key:
            return 1.1
        if self.nature_down == stat_key and self.nature_up != stat_key:
            return 0.9
        return 1.0

    def reset_volatile(self) -> None:
        self.atk_rank = self.def_rank = self.spa_rank = self.spd_rank = self.spe_rank = 0
        self.sub_hp = 0
        self.protect_streak = 0
        self.protected_this_turn = False
        self.flinched_this_turn = False
        self.yawn_turns = 0
        self.taunt_turns = 0
        self.encore_turns = 0
        self.encore_move_id = None
        self.last_move_id = None
        self.locked_move_id = None
        self.charging_move_id = None
        if self.status == "もうどく":
            self.toxic_counter = 1

    def clone(self) -> "SimPokemon":
        c = SimPokemon(
            base_id=self.base_id,
            master=self.master,
            ability=self.ability,
            item=self.item,
            moves=self.moves,
            ev_hp=self.ev_hp,
            ev_atk=self.ev_atk,
            ev_def=self.ev_def,
            ev_spa=self.ev_spa,
            ev_spd=self.ev_spd,
            ev_spe=self.ev_spe,
            nature_up=self.nature_up,
            nature_down=self.nature_down,
            max_hp=self.max_hp,
            current_hp=self.current_hp,
            atk_rank=self.atk_rank,
            def_rank=self.def_rank,
            spa_rank=self.spa_rank,
            spd_rank=self.spd_rank,
            spe_rank=self.spe_rank,
            status=self.status,
            sleep_turns=self.sleep_turns,
            toxic_counter=self.toxic_counter,
            sub_hp=self.sub_hp,
            protect_streak=self.protect_streak,
            protected_this_turn=False,
            flinched_this_turn=False,
            yawn_turns=self.yawn_turns,
            taunt_turns=self.taunt_turns,
            encore_turns=self.encore_turns,
            encore_move_id=self.encore_move_id,
            last_move_id=self.last_move_id,
            locked_move_id=self.locked_move_id,
            charging_move_id=self.charging_move_id,
            has_mega_evolved=self.has_mega_evolved,
            disguise_broken=self.disguise_broken,
            booster_used=self.booster_used,
        )
        for attr in ("_override_type", "_protean_used", "_just_switched_in", "_slow_start_turns", "_flash_fire_boost", "_charged_boost", "_bond_used", "_imposter_orig"):
            if hasattr(self, attr):
                setattr(c, attr, getattr(self, attr))
        return c

    @property
    def is_fainted(self) -> bool:
        return self.current_hp <= 0

    def eff_speed(self, field: FieldState) -> int:
        s = calc_stat(self.master.base_spe, self.ev_spe, False, self.nat_mult("spe")) * rank_mult(self.spe_rank)
        it = effective_item(self)
        if it and "スカーフ" in it:
            s *= 1.5
        if self.ability == "かるわざ" and self.item is None:
            s *= 2.0
        if self.ability == "スロースタート" and getattr(self, "_slow_start_turns", 0) > 0:
            s *= 0.5
        if self.status is not None and self.ability == "はやあし":
            s *= 1.5
        elif self.status == "まひ":
            s *= 0.5
        if field.weather == "rain" and self.ability == "すいすい":
            s *= 2.0
        elif field.weather == "sun" and self.ability == "ようりょくそ":
            s *= 2.0
        elif field.weather == "sand" and self.ability == "すなかき":
            s *= 2.0
        elif field.weather == "snow" and self.ability == "ゆきかき":
            s *= 2.0
        elif field.terrain == "electric" and self.ability == "サーフテール":
            s *= 2.0
        return max(1, int(s))


@dataclass
class SimTeam:
    members: List[SimPokemon]
    active_idx: int = 0
    used_mega: bool = False
    stealth_rock: bool = False
    spikes: int = 0
    toxic_spikes: int = 0
    reflect_turns: int = 0
    light_screen_turns: int = 0
    aurora_veil_turns: int = 0
    tailwind_turns: int = 0

    def clone(self) -> "SimTeam":
        return SimTeam(
            members=[m.clone() for m in self.members],
            active_idx=self.active_idx,
            used_mega=self.used_mega,
            stealth_rock=self.stealth_rock,
            spikes=self.spikes,
            toxic_spikes=self.toxic_spikes,
            reflect_turns=self.reflect_turns,
            light_screen_turns=self.light_screen_turns,
            aurora_veil_turns=self.aurora_veil_turns,
            tailwind_turns=self.tailwind_turns,
        )

    @property
    def active(self) -> SimPokemon:
        return self.members[self.active_idx]

    @property
    def alive_count(self) -> int:
        return sum(1 for m in self.members if not m.is_fainted)

    @property
    def is_defeated(self) -> bool:
        return all(m.is_fainted for m in self.members)

    def legal_actions(self, db: MasterDB, expand_mega: bool, opp_team: Optional["SimTeam"] = None) -> List[Tuple[str, int, bool]]:
        if self.is_defeated:
            return []
        if self.active.is_fainted:
            return [("switch", i, False) for i, m in enumerate(self.members) if i != self.active_idx and not m.is_fainted]

        actions: List[Tuple[str, int, bool]] = []
        it = effective_item(self.active)
        can_mega = (
            expand_mega
            and not self.used_mega
            and not self.active.has_mega_evolved
            and getattr(self.active, "_imposter_orig", None) is None
            and it is not None
            and (self.active.master.pokemon_id, it) in db.mega_by_base_item
        )

        is_vest = bool(it and "チョッキ" in it)
        forced_id = (
            self.active.charging_move_id
            if self.active.charging_move_id is not None
            else (self.active.encore_move_id if self.active.encore_turns > 0 else self.active.locked_move_id)
        )
        damp_active = (self.active.ability == "しめりけ") or (opp_team is not None and not opp_team.active.is_fainted and opp_team.active.ability == "しめりけ")

        for idx, mv in enumerate(self.active.moves):
            if damp_active and mv.name in ab.EXPLOSION_MOVES:
                continue
            is_status = ("変化" in mv.category or mv.power <= 0)
            if is_status and (is_vest or self.active.taunt_turns > 0):
                continue
            if forced_id is not None and mv.move_id != forced_id:
                continue
            if can_mega:
                actions.append(("move", idx, True))
            actions.append(("move", idx, False))

        if self.active.charging_move_id is not None and actions:

            return actions

        if not actions:
            for idx in range(len(self.active.moves)):
                actions.append(("move", idx, False))

        can_switch = True if opp_team is None else ab.can_switch_out(db, self, opp_team)
        if can_switch:
            for i, m in enumerate(self.members):
                if i != self.active_idx and not m.is_fainted:
                    actions.append(("switch", i, False))
        return actions


def is_mega_holder(db: MasterDB, mon: SimPokemon) -> bool:
    return bool(mon.item and (mon.base_id, mon.item) in db.mega_by_base_item)


def classify_role(mon: SimPokemon) -> str:
    mv_names = {m.name for m in mon.moves}
    item = mon.item or ""

    has_hazard = bool(mv_names & HAZARD_MOVES)
    has_screen = bool(mv_names & SCREEN_MOVES) or ("トリックルーム" in mv_names)
    has_yawn = "あくび" in mv_names
    has_heal = bool(mv_names & HEAL_MOVES)
    has_pivot = bool(mv_names & PIVOT_MOVES)
    has_status_inflict = bool(mv_names & (BURN_MOVES | PARA_MOVES | TOXIC_MOVES))
    has_boost = bool(mv_names & set(BOOST_MOVES.keys()))
    is_def_item = any(k in item for k in ("たべのこし", "ゴツゴツ", "オボン", "きせき", "ブーツ", "チョッキ", "ヘドロ"))
    is_def_ev = (mon.ev_hp + mon.ev_def + mon.ev_spd) >= 40

    if has_hazard or has_screen or (has_yawn and not has_boost):
        return "lead_setup"
    if has_boost and not is_def_item:
        return "sweeper"
    if has_heal or (is_def_item and (has_pivot or has_status_inflict or is_def_ev)):
        return "cushion"
    if has_boost:
        return "sweeper"
    return "attacker"


def make_set_signature(mon: SimPokemon, role: str) -> str:
    mv_str = ",".join(sorted(m.name for m in mon.moves))
    return f"{role}|{mon.item or 'なし'}|{mv_str}"


def def_types_of(mon: SimPokemon) -> Tuple[int, Optional[int]]:
    ov = getattr(mon, "_override_type", None)
    if ov is not None:
        return ov, None
    return mon.master.type1_id, mon.master.type2_id


def type_effectiveness(db: MasterDB, move_type: int, def1: int, def2: Optional[int]) -> float:
    if move_type < 0:
        return 1.0
    m1 = db.type_chart.get((move_type, def1), 1.0)
    m2 = db.type_chart.get((move_type, def2), 1.0) if (def2 is not None and def2 != def1) else 1.0
    return m1 * m2



def _set_weather(field: FieldState, weather: Optional[str], item: Optional[str] = None) -> None:
    if weather is None:
        field.weather = None
        field.weather_turns = 0
    elif field.weather != weather or field.weather_turns <= 0:
        turns = 5
        if item:
            if (
                (weather == "sun" and "あついいわ" in item)
                or (weather == "rain" and "しめったいわ" in item)
                or (weather == "sand" and "さらさらいわ" in item)
                or (weather == "snow" and "つめたいいわ" in item)
            ):
                turns = 8
        field.weather = weather
        field.weather_turns = turns


def _set_terrain(field: FieldState, terrain: Optional[str], item: Optional[str] = None) -> None:
    if terrain is None:
        field.terrain = None
        field.terrain_turns = 0
    elif field.terrain != terrain or field.terrain_turns <= 0:
        turns = 8 if (item and "グランドコート" in item) else 5
        field.terrain = terrain
        field.terrain_turns = turns

def on_switch_in(db: MasterDB, team: SimTeam, opp_team: SimTeam, field: FieldState) -> None:
    p = team.active
    if p.is_fainted:
        return

    it = effective_item(p)
    has_boots = bool(it and "ブーツ" in it)
    t1, t2 = def_types_of(p)
    if not has_boots and p.ability != "マジックガード":
        if team.stealth_rock:
            eff = type_effectiveness(db, tid(db, "いわ"), t1, t2)
            dmg = max(1, int(p.max_hp * eff / 8.0))
            p.current_hp = max(0, p.current_hp - dmg)
        if not p.is_fainted and team.spikes > 0 and is_grounded(db, p):
            div = {1: 8, 2: 6, 3: 4}.get(team.spikes, 8)
            p.current_hp = max(0, p.current_hp - max(1, p.max_hp // div))
        if not p.is_fainted and team.toxic_spikes > 0 and is_grounded(db, p):
            t_poi = tid(db, "どく")
            if t1 == t_poi or t2 == t_poi:
                team.toxic_spikes = 0
            else:
                st = "もうどく" if team.toxic_spikes >= 2 else "どく"
                if ab.can_apply_status_ext(db, None, p, st, field):
                    p.status = st
                    if st == "もうどく":
                        p.toxic_counter = 1
                    check_and_consume_lum_berry(p)

    if p.is_fainted:
        return

    if p.ability == "すなおこし":
        _set_weather(field, "sand", effective_item(p))
    elif p.ability == "あめふらし":
        _set_weather(field, "rain", effective_item(p))
    elif p.ability == "ひでり":
        _set_weather(field, "sun", effective_item(p))
    elif p.ability == "ゆきふらし":
        _set_weather(field, "snow", effective_item(p))
    elif p.ability == "エレキメイカー":
        _set_terrain(field, "electric", effective_item(p))
    elif p.ability == "グラスメイカー":
        _set_terrain(field, "grassy", effective_item(p))
    elif p.ability == "サイコメイカー":
        _set_terrain(field, "psychic", effective_item(p))
    elif p.ability == "ミストメイカー":
        _set_terrain(field, "misty", effective_item(p))
    elif p.ability == "バリアフリー":
        team.reflect_turns = team.light_screen_turns = team.aurora_veil_turns = 0
        opp_team.reflect_turns = opp_team.light_screen_turns = opp_team.aurora_veil_turns = 0
    elif p.ability == "きみょうなくすり":
        for m in team.members:
            m.atk_rank = m.def_rank = m.spa_rank = m.spd_rank = m.spe_rank = 0

    if effective_item(p) == "ブーストエナジー" and not p.booster_used:
        stats_now = [
            ("atk", calc_stat(p.master.base_atk, p.ev_atk, False, p.nat_mult("atk"))),
            ("def", calc_stat(p.master.base_def, p.ev_def, False, p.nat_mult("def"))),
            ("spa", calc_stat(p.master.base_spa, p.ev_spa, False, p.nat_mult("spa"))),
            ("spd", calc_stat(p.master.base_spd, p.ev_spd, False, p.nat_mult("spd"))),
            ("spe", calc_stat(p.master.base_spe, p.ev_spe, False, p.nat_mult("spe"))),
        ]
        top_st = max(stats_now, key=lambda kv: kv[1])[0]
        ab.apply_stat_change(p, top_st, 1, source=p, is_opponent_effect=False)
        p.booster_used = True
        p.item = None

    ab.on_switch_in_ability(db, team, opp_team, field)


def choose_best_bench(
    db: MasterDB,
    team: SimTeam,
    opp: SimPokemon,
    baton_src: Optional[SimPokemon] = None,
) -> Optional[int]:
    bench = [i for i, m in enumerate(team.members) if i != team.active_idx and not m.is_fainted]
    if not bench:
        return None
    opp_t1, opp_t2 = def_types_of(opp)
    opp_types = [t for t in (opp_t1, opp_t2) if t is not None]

    def score_idx(i: int) -> float:
        m = team.members[i]
        t1, t2 = def_types_of(m)
        hp_r = m.current_hp / max(1, m.max_hp)
        worst_eff = max((type_effectiveness(db, ot, t1, t2) for ot in opp_types), default=1.0)
        resist_score = 1.5 - worst_eff
        baton_bonus = 0.0
        if baton_src is not None:
            atk_s = calc_stat(m.master.base_atk, m.ev_atk, False, 1.1 if m.nature_up == "atk" else (0.9 if m.nature_down == "atk" else 1.0))
            spa_s = calc_stat(m.master.base_spa, m.ev_spa, False, 1.1 if m.nature_up == "spa" else (0.9 if m.nature_down == "spa" else 1.0))
            if baton_src.atk_rank > 0:
                baton_bonus += (atk_s / 180.0) * 0.45 * baton_src.atk_rank
            if baton_src.spa_rank > 0:
                baton_bonus += (spa_s / 180.0) * 0.45 * baton_src.spa_rank
            if baton_src.spe_rank > 0:
                baton_bonus += (max(atk_s, spa_s) / 180.0) * 0.38 * baton_src.spe_rank
            if baton_src.def_rank > 0 or baton_src.spd_rank > 0:
                baton_bonus += 0.25
            baton_bonus = min(1.8, baton_bonus)
        return hp_r * 1.2 + resist_score * (0.75 if baton_src is not None else 1.0) + baton_bonus

    return max(bench, key=score_idx)


FIVE_POINT_ROLLS: Tuple[float, ...] = (0.85, 0.8875, 0.925, 0.9625, 1.0)
NON_TERMINAL_V_MAX: float = 30.0
TERMINAL_V_MAX: float = 1000.0


def calc_damage(
    db: MasterDB,
    atk: SimPokemon,
    dfn: SimPokemon,
    move: MoveMaster,
    field: FieldState,
    atk_team: Optional[SimTeam] = None,
    def_team: Optional[SimTeam] = None,
    acted_second: bool = False,
    is_crit: bool = False,
    roll_mult: float = 0.925,
) -> int:
    if move.power <= 0 or "変化" in move.category:
        return 0
    is_phys = "物理" in move.category

    eff_move_type, type_mult = ab.get_effective_move_type_and_mult(db, atk, move)
    dfn_ab = ab._eff_dfn_ability(atk, dfn)

    t_gnd, t_fir, t_wat, t_ele, t_gra, t_ice, t_psy, t_dra, t_rok = (
        tid(db, "じめん"), tid(db, "ほのお"), tid(db, "みず"), tid(db, "でんき"),
        tid(db, "くさ"), tid(db, "こおり"), tid(db, "エスパー"), tid(db, "ドラゴン"), tid(db, "いわ"),
    )

    if eff_move_type == t_gnd and not is_grounded(db, dfn):
        return 0
    if eff_move_type == t_fir and dfn_ab == "もらいび":
        return 0
    if eff_move_type == t_wat and dfn_ab in ("ちょすい", "よびみず", "かんそうはだ"):
        return 0
    if eff_move_type == t_ele and dfn_ab in ("ちくでん", "ひらいしん", "でんきエンジン"):
        return 0
    if eff_move_type == t_gra and dfn_ab == "そうしょく":
        return 0
    if field.terrain == "psychic" and move.priority > 0 and is_grounded(db, dfn):
        return 0

    t1, t2 = def_types_of(dfn)
    eff = type_effectiveness(db, eff_move_type, t1, t2)
    if eff <= 0.0:
        return 0

    atk_rank_use = 0 if dfn_ab == "てんねん" else (max(0, atk.atk_rank) if is_crit else atk.atk_rank)
    spa_rank_use = 0 if dfn_ab == "てんねん" else (max(0, atk.spa_rank) if is_crit else atk.spa_rank)
    def_rank_use = 0 if atk.ability == "てんねん" else (min(0, dfn.def_rank) if is_crit else dfn.def_rank)
    spd_rank_use = 0 if atk.ability == "てんねん" else (min(0, dfn.spd_rank) if is_crit else dfn.spd_rank)

    dfn_it = effective_item(dfn)
    atk_it = effective_item(atk)

    if is_phys:
        a = calc_stat(atk.master.base_atk, atk.ev_atk, False, atk.nat_mult("atk")) * rank_mult(atk_rank_use)
        d = calc_stat(dfn.master.base_def, dfn.ev_def, False, dfn.nat_mult("def")) * rank_mult(def_rank_use)
        if field.weather == "snow" and t_ice in (t1, t2):
            d *= 1.5
    else:
        a = calc_stat(atk.master.base_spa, atk.ev_spa, False, atk.nat_mult("spa")) * rank_mult(spa_rank_use)
        d = calc_stat(dfn.master.base_spd, dfn.ev_spd, False, dfn.nat_mult("spd")) * rank_mult(spd_rank_use)
        if dfn_it and "チョッキ" in dfn_it:
            d *= 1.5
        if field.weather == "sand" and t_rok in (t1, t2):
            d *= 1.5

    if dfn_it and "きせき" in dfn_it:
        d *= 1.5
    if is_phys and atk.ability in ("ちからもち", "ヨガパワー"):
        a *= 2.0

    base_power = int(move.power)
    eff_code = getattr(move, "effect_code", "") or ""
    if move.name in ("ドラゴンエナジー", "ふんか", "しおふき") or "POWER_SCALE_SELF_HP_HIGH" in eff_code:
        base_power = max(1, min(150, int(150 * atk.current_hp / max(1, atk.max_hp))))
    elif move.name in ("きしかいせい", "じたばた") or "POWER_SCALE_SELF_HP_LOW" in eff_code:
        hp_frac48 = (atk.current_hp * 48) // max(1, atk.max_hp)
        if hp_frac48 <= 1:
            base_power = 200
        elif hp_frac48 <= 4:
            base_power = 150
        elif hp_frac48 <= 9:
            base_power = 100
        elif hp_frac48 <= 16:
            base_power = 80
        elif hp_frac48 <= 32:
            base_power = 40
        else:
            base_power = 20
    elif move.name in ("しぼりとる", "にぎりつぶす") or "POWER_SCALE_TARGET_HP:120" in eff_code:
        base_power = max(1, min(120, int(120 * dfn.current_hp / max(1, dfn.max_hp))))
    elif move.name == "ハードプレス" or "POWER_SCALE_TARGET_HP:100" in eff_code:
        base_power = max(1, min(100, int(100 * dfn.current_hp / max(1, dfn.max_hp))))

    power = float(base_power) * type_mult
    if atk_it == "いかさまダイス" and move.name in ab.MULTI_HIT_MOVES:
        power *= 1.35

    dmg = (((22.0 * power * a / max(1.0, d)) / 50.0) + 2.0) * roll_mult

    atk_t1, atk_t2 = def_types_of(atk)
    if eff_move_type == atk_t1 or eff_move_type == atk_t2:
        dmg *= 2.0 if atk.ability == "てきおうりょく" else 1.5

    if field.weather == "sun":
        if eff_move_type == t_fir:
            dmg *= 1.5
        elif eff_move_type == t_wat:
            dmg *= 0.5
    elif field.weather == "rain":
        if eff_move_type == t_wat:
            dmg *= 1.5
        elif eff_move_type == t_fir:
            dmg *= 0.5

    if is_grounded(db, atk):
        if field.terrain == "electric" and eff_move_type == t_ele:
            dmg *= 1.3
        elif field.terrain == "grassy" and eff_move_type == t_gra:
            dmg *= 1.3
        elif field.terrain == "psychic" and eff_move_type == t_psy:
            dmg *= 1.3
    if field.terrain == "misty" and eff_move_type == t_dra and is_grounded(db, dfn):
        dmg *= 0.5
    if field.terrain == "grassy" and move.name in ("じしん", "じならし"):
        dmg *= 0.5

    dmg *= eff

    if is_phys and atk.status == "やけど" and atk.ability != "こんじょう":
        dmg *= 0.5
    if atk_it:
        if is_phys and "ハチマキ" in atk_it and "こだわり" in atk_it:
            dmg *= 1.5
        elif not is_phys and "メガネ" in atk_it and "こだわり" in atk_it:
            dmg *= 1.5
        elif "いのちのたま" in atk_it:
            dmg *= 1.3
        elif "パンチグローブ" in atk_it and move.name in ab.PUNCH_MOVES:
            dmg *= 1.1
        elif "ようせいのハネ" in atk_it and eff_move_type == tid(db, "フェアリー"):
            dmg *= 1.2
        elif "たつじんのおび" in atk_it and eff >= 2.0:
            dmg *= 1.2

    if atk.ability == "テクニシャン" and base_power <= 60:
        dmg *= 1.5
    if atk.ability == "かたいツメ" and ab.is_contact_move(atk, move):
        dmg *= 1.3
    if atk.ability == "おやこあい":
        dmg *= 1.25
    if dfn_ab in ("マルチスケイル", "ファントムガード") and dfn.current_hp == dfn.max_hp and dfn.sub_hp <= 0:
        dmg *= 0.5

    if def_team is not None and not is_crit and atk.ability != "すりぬけ":
        if is_phys and (def_team.reflect_turns > 0 or def_team.aurora_veil_turns > 0):
            dmg *= 0.5
        elif not is_phys and (def_team.light_screen_turns > 0 or def_team.aurora_veil_turns > 0):
            dmg *= 0.5

    if is_crit:
        dmg *= 2.25 if atk.ability == "スナイパー" else 1.5

    dummy_team = atk_team if atk_team is not None else SimTeam(members=[atk])
    dmg = ab.modify_damage_ext(db, atk, dfn, dummy_team, move, eff_move_type, dmg, eff, field, acted_second=acted_second)
    if dmg <= 0.0:
        return 0

    return max(1, int(dmg))


def apply_mega(db: MasterDB, team: SimTeam, opp_team: SimTeam, field: FieldState) -> None:
    p = team.active
    it = effective_item(p)
    if team.used_mega or p.has_mega_evolved or p.is_fainted or not it:
        return
    mega_id = db.mega_by_base_item.get((p.master.pokemon_id, it))
    if mega_id is None:
        return
    mega_m = db.pokemon_by_id.get(mega_id)
    if mega_m is None:
        return
    p.master = mega_m
    if mega_m.ability1_id is not None:
        p.ability = db.ability_name_by_id.get(mega_m.ability1_id, p.ability)
    p.has_mega_evolved = True
    team.used_mega = True
    if p.ability == "ひでり":
        _set_weather(field, "sun", it)
    elif p.ability == "すなおこし":
        _set_weather(field, "sand", it)
    ab.on_switch_in_ability(db, team, opp_team, field)


def step_turn(
    db: MasterDB,
    p_team: SimTeam,
    o_team: SimTeam,
    field: FieldState,
    p_act: Tuple[str, int, bool],
    o_act: Tuple[str, int, bool],
    rng: Optional[random.Random] = None,
    roll_mult: Optional[float] = None,
) -> Tuple[SimTeam, SimTeam, FieldState]:
    pt = p_team.clone()
    ot = o_team.clone()
    fd = field.clone()

    if p_act[0] == "switch":
        ab.on_switch_out_ability(pt.active)
        pt.active.reset_volatile()
        pt.active_idx = p_act[1]
        on_switch_in(db, pt, ot, fd)
    if o_act[0] == "switch":
        ab.on_switch_out_ability(ot.active)
        ot.active.reset_volatile()
        ot.active_idx = o_act[1]
        on_switch_in(db, ot, pt, fd)

    if p_act[0] == "move" and p_act[2]:
        apply_mega(db, pt, ot, fd)
    if o_act[0] == "move" and o_act[2]:
        apply_mega(db, ot, pt, fd)

    order: List[Tuple[int, Tuple[str, int, bool]]] = []
    if p_act[0] == "move" and o_act[0] == "move":
        pm = pt.active.moves[p_act[1]]
        om = ot.active.moves[o_act[1]]
        p_prio = ab.get_effective_priority(db, pt.active, pm)
        o_prio = ab.get_effective_priority(db, ot.active, om)
        if p_prio != o_prio:
            p_first = p_prio > o_prio
        elif pt.active.ability == "あとだし" and ot.active.ability != "あとだし":
            p_first = False
        elif ot.active.ability == "あとだし" and pt.active.ability != "あとだし":
            p_first = True
        else:
            ps = pt.active.eff_speed(fd) * (2 if pt.tailwind_turns > 0 else 1)
            os_ = ot.active.eff_speed(fd) * (2 if ot.tailwind_turns > 0 else 1)
            if ps != os_:
                p_first = (ps < os_) if fd.trick_room_turns > 0 else (ps > os_)
            else:
                p_first = (rng.random() < 0.5) if rng else True
        order = [(0, p_act), (1, o_act)] if p_first else [(1, o_act), (0, p_act)]
    elif p_act[0] == "move":
        order = [(0, p_act)]
    elif o_act[0] == "move":
        order = [(1, o_act)]

    phazed_sides = set()
    acted_count = 0
    for side, act in order:
        if side in phazed_sides:
            continue
        atk_team, def_team = (pt, ot) if side == 0 else (ot, pt)
        atk, dfn = atk_team.active, def_team.active
        if atk.is_fainted or dfn.is_fainted or act[1] >= len(atk.moves):
            continue

        acted_second = acted_count > 0
        acted_count += 1

        if atk.flinched_this_turn:
            atk.flinched_this_turn = False
            atk.protect_streak = 0
            continue

        if atk.status == "ねむり":
            if atk.sleep_turns > 0:
                atk.sleep_turns -= 1
                if atk.sleep_turns > 0:
                    atk.protect_streak = 0
                    continue
            atk.status = None

        if atk.status == "まひ" and rng is not None and rng.random() < 0.25:
            atk.protect_streak = 0
            continue

        mv = atk.moves[act[1]]
        if mv.name not in PROTECT_MOVES:
            atk.protect_streak = 0
        atk_it = effective_item(atk)
        if atk_it and "こだわり" in atk_it and atk.locked_move_id is None:
            atk.locked_move_id = mv.move_id
        atk.last_move_id = mv.move_id
        if mv.name in ("ソーラービーム", "ソーラーブレード"):
            _is_chg = atk.charging_move_id == mv.move_id
            _skip_chg = (fd.weather == "sun") or (atk.ability == "メガソーラー")
            if _is_chg:
                atk.charging_move_id = None
            elif not _skip_chg and effective_item(atk) == "パワフルハーブ":
                atk.item = None
            elif not _skip_chg:
                atk.charging_move_id = mv.move_id
                continue

        if mv.name == "ふいうち":
            opp_act = o_act if side == 0 else p_act
            opp_is_attacking = False
            if not acted_second and opp_act[0] == "move" and opp_act[1] < len(dfn.moves):
                opp_mv = dfn.moves[opp_act[1]]
                opp_is_status = ("変化" in opp_mv.category) or (
                    opp_mv.power <= 0 and "POWER_SCALE" not in (getattr(opp_mv, "effect_code", "") or "")
                )
                opp_is_attacking = not opp_is_status
            if not opp_is_attacking:
                continue

        if mv.name in PROTECT_MOVES:
            succ_prob = 1.0 / (2 ** atk.protect_streak)
            if rng is None or rng.random() < succ_prob:
                atk.protected_this_turn = True
                atk.protect_streak += 1
            else:
                atk.protect_streak = 0
            continue

        if mv.name == "バトンタッチ":
            nxt = choose_best_bench(db, atk_team, dfn, baton_src=atk)
            if nxt is not None:
                saved_ranks = (atk.atk_rank, atk.def_rank, atk.spa_rank, atk.spd_rank, atk.spe_rank)
                saved_sub = atk.sub_hp
                ab.on_switch_out_ability(atk)
                atk.reset_volatile()
                incoming_mon = atk_team.members[nxt]
                incoming_mon.atk_rank, incoming_mon.def_rank, incoming_mon.spa_rank, incoming_mon.spd_rank, incoming_mon.spe_rank = saved_ranks
                incoming_mon.sub_hp = saved_sub
                atk_team.active_idx = nxt
                on_switch_in(db, atk_team, def_team, fd)
            continue

        if mv.name == "みがわり":
            cost = max(1, atk.max_hp // 4)
            if atk.sub_hp <= 0 and atk.current_hp > cost:
                atk.current_hp -= cost
                atk.sub_hp = cost
            continue

        is_status = ("変化" in mv.category or mv.power <= 0)
        dfn_ab = ab._eff_dfn_ability(atk, dfn)

        if is_status and atk.ability == "いたずらごころ" and ab._has_type(dfn, tid(db, "あく")):
            if mv.name not in (HEAL_MOVES | BOOST_MOVES.keys() | WEATHER_MOVES.keys() | TERRAIN_MOVES.keys() | {"トリックルーム", "おいかぜ", "リフレクター", "ひかりのかべ", "オーロラベール"}):
                continue

        if is_status and dfn_ab == "おうごんのからだ":
            if mv.name not in (HEAL_MOVES | BOOST_MOVES.keys() | HAZARD_MOVES | WEATHER_MOVES.keys() | TERRAIN_MOVES.keys() | {"トリックルーム", "おいかぜ", "リフレクター", "ひかりのかべ", "オーロラベール"}):
                continue

        pierce_protect = False
        if dfn.protected_this_turn:
            self_or_field_move = (
                mv.name in HEAL_MOVES
                or mv.name in BOOST_MOVES
                or mv.name in HAZARD_MOVES
                or mv.name in WEATHER_MOVES
                or mv.name in TERRAIN_MOVES
                or mv.name in SCREEN_MOVES
                or mv.name == "トリックルーム"
            )
            if not self_or_field_move:
                if not is_status and atk.ability in ("ふかしのこぶし", "かんつうドリル") and ab.is_contact_move(atk, mv):
                    pierce_protect = True
                else:
                    continue

        hit_prob = ab.get_effective_accuracy(db, atk, dfn, mv, fd)
        if rng is not None and rng.random() > hit_prob:
            continue

        if is_status:
            reflect_target = dfn_ab == "マジックミラー" and mv.name in (
                HAZARD_MOVES | BURN_MOVES | PARA_MOVES | TOXIC_MOVES | {"あくび", "ちょうはつ", "アンコール", "すてゼリフ"}
            )
            eff_atk, eff_dfn = (dfn, atk) if reflect_target else (atk, dfn)
            eff_atk_team, eff_def_team = (def_team, atk_team) if reflect_target else (atk_team, def_team)

            if mv.name in HEAL_MOVES:
                atk.current_hp = min(atk.max_hp, atk.current_hp + max(1, atk.max_hp // 2))
            elif mv.name in BOOST_MOVES:
                for st, delta in BOOST_MOVES[mv.name].items():
                    ab.apply_stat_change(atk, st, delta, source=atk, is_opponent_effect=False)
            elif mv.name == "ステルスロック":
                eff_def_team.stealth_rock = True
            elif mv.name == "まきびし":
                eff_def_team.spikes = min(3, eff_def_team.spikes + 1)
            elif mv.name == "どくびし":
                eff_def_team.toxic_spikes = min(2, eff_def_team.toxic_spikes + 1)
            elif mv.name in ("リフレクター", "ひかりのかべ", "オーロラベール"):
                dur = 8 if effective_item(atk) == "ひかりのねんど" else 5
                if mv.name == "リフレクター":
                    atk_team.reflect_turns = dur
                elif mv.name == "ひかりのかべ":
                    atk_team.light_screen_turns = dur
                elif mv.name == "オーロラベール" and fd.weather == "snow":
                    atk_team.aurora_veil_turns = dur
            elif mv.name == "おいかぜ":
                atk_team.tailwind_turns = 4
            elif mv.name == "きりばらい":
                atk_team.stealth_rock = def_team.stealth_rock = False
                atk_team.spikes = def_team.spikes = 0
                atk_team.toxic_spikes = def_team.toxic_spikes = 0
                def_team.reflect_turns = def_team.light_screen_turns = def_team.aurora_veil_turns = 0
                fd.terrain, fd.terrain_turns = None, 0
            elif mv.name in WEATHER_MOVES:
                _set_weather(fd, WEATHER_MOVES[mv.name], effective_item(atk))
            elif mv.name in TERRAIN_MOVES:
                _set_terrain(fd, TERRAIN_MOVES[mv.name], effective_item(atk))
            elif mv.name == "トリックルーム":
                fd.trick_room_turns = 0 if fd.trick_room_turns > 0 else 5
            elif mv.name == "あくび":
                if eff_dfn.yawn_turns == 0 and ab.can_apply_status_ext(db, eff_atk, eff_dfn, "ねむり", fd, mv.name):
                    eff_dfn.yawn_turns = 2
            elif mv.name == "ちょうはつ":
                if eff_dfn.sub_hp <= 0 and ab._eff_dfn_ability(eff_atk, eff_dfn) not in ("どんかん", "アロマベール"):
                    eff_dfn.taunt_turns = 3
                    check_and_consume_mental_herb(eff_dfn)
            elif mv.name == "アンコール":
                if eff_dfn.encore_turns <= 0 and eff_dfn.last_move_id is not None and ab._eff_dfn_ability(eff_atk, eff_dfn) != "アロマベール":
                    eff_dfn.encore_move_id = eff_dfn.last_move_id
                    eff_dfn.encore_turns = 3
                    check_and_consume_mental_herb(eff_dfn)
            elif mv.name in ("ふきとばし", "ほえる"):
                if ab._eff_dfn_ability(atk, dfn) not in ("きゅうばん", "ばんけん"):
                    bench = [i for i, m in enumerate(def_team.members) if i != def_team.active_idx and not m.is_fainted]
                    if bench:
                        ab.on_switch_out_ability(dfn)
                        dfn.reset_volatile()
                        def_team.active_idx = rng.choice(bench) if rng else bench[0]
                        on_switch_in(db, def_team, atk_team, fd)
                        phazed_sides.add(1 - side)
            elif mv.name in BURN_MOVES:
                if ab.can_apply_status_ext(db, eff_atk, eff_dfn, "やけど", fd, mv.name):
                    eff_dfn.status = "やけど"
                    check_and_consume_lum_berry(eff_dfn)
            elif mv.name in PARA_MOVES:
                if ab.can_apply_status_ext(db, eff_atk, eff_dfn, "まひ", fd, mv.name):
                    eff_dfn.status = "まひ"
                    check_and_consume_lum_berry(eff_dfn)
            elif mv.name in TOXIC_MOVES:
                if ab.can_apply_status_ext(db, eff_atk, eff_dfn, "もうどく", fd, mv.name):
                    eff_dfn.status = "もうどく"
                    eff_dfn.toxic_counter = 1
                    check_and_consume_lum_berry(eff_dfn)
            elif mv.name == "すてゼリフ":
                if eff_dfn.sub_hp <= 0:
                    if effective_item(eff_dfn) != "クリアチャーム":
                        ab.apply_stat_change(eff_dfn, "atk", -1, source=eff_atk, is_opponent_effect=True)
                        ab.apply_stat_change(eff_dfn, "spa", -1, source=eff_atk, is_opponent_effect=True)
                nxt = choose_best_bench(db, atk_team, dfn)
                if nxt is not None:
                    ab.on_switch_out_ability(atk)
                    atk.reset_volatile()
                    atk_team.active_idx = nxt
                    on_switch_in(db, atk_team, def_team, fd)
            continue

        is_crit = False
        if rng is not None and dfn_ab not in ("カブトアーマー", "シェルアーマー"):
            crit_rate = (1.0 / 8.0) if (atk.ability == "きょううん" or mv.name in ("つじぎり", "リーフブレード", "サイコカッター", "ストーンエッジ", "エアカッター", "クロスポイズン")) else (1.0 / 24.0)
            if atk.ability == "ひとでなし" and dfn.status in ("どく", "もうどく"):
                crit_rate = 1.0
            is_crit = rng.random() < crit_rate

        eff_move_type, _ = ab.get_effective_move_type_and_mult(db, atk, mv)
        eff_roll = roll_mult if roll_mult is not None else (rng.choice(FIVE_POINT_ROLLS) if rng is not None else 0.925)
        dmg = calc_damage(db, atk, dfn, mv, fd, atk_team=atk_team, def_team=def_team, acted_second=acted_second, is_crit=is_crit, roll_mult=eff_roll)
        if pierce_protect:
            dmg = max(1, dmg // 4)
        if rng is None:
            dmg = int(dmg * hit_prob)

        if dmg == 0:
            if eff_move_type == tid(db, "ほのお") and dfn_ab == "もらいび":
                setattr(dfn, "_flash_fire_boost", True)
            elif eff_move_type == tid(db, "みず") and dfn_ab in ("ちょすい", "かんそうはだ"):
                dfn.current_hp = min(dfn.max_hp, dfn.current_hp + max(1, dfn.max_hp // 4))
            elif eff_move_type == tid(db, "みず") and dfn_ab == "よびみず":
                ab.apply_stat_change(dfn, "spa", 1, source=dfn, is_opponent_effect=False)
            elif eff_move_type == tid(db, "でんき") and dfn_ab == "ちくでん":
                dfn.current_hp = min(dfn.max_hp, dfn.current_hp + max(1, dfn.max_hp // 4))
            elif eff_move_type == tid(db, "でんき") and dfn_ab == "ひらいしん":
                ab.apply_stat_change(dfn, "spa", 1, source=dfn, is_opponent_effect=False)
            elif eff_move_type == tid(db, "でんき") and dfn_ab == "でんきエンジン":
                ab.apply_stat_change(dfn, "spe", 1, source=dfn, is_opponent_effect=False)
            elif eff_move_type == tid(db, "くさ") and dfn_ab == "そうしょく":
                ab.apply_stat_change(dfn, "atk", 1, source=dfn, is_opponent_effect=False)
            elif eff_move_type == tid(db, "じめん") and dfn_ab == "どしょく":
                dfn.current_hp = min(dfn.max_hp, dfn.current_hp + max(1, dfn.max_hp // 4))

        if dmg > 0:
            if dfn_ab == "ばけのかわ" and not dfn.disguise_broken and dfn.sub_hp <= 0:
                dfn.disguise_broken = True
                dfn.current_hp = max(0, dfn.current_hp - max(1, dfn.max_hp // 8))
                dmg = 0
            elif dfn.sub_hp > 0 and mv.name not in ab.SOUND_MOVES and atk.ability not in ("すりぬけ", "すじがねいり"):
                dfn.sub_hp = max(0, dfn.sub_hp - dmg)
            else:
                dfn_it = effective_item(dfn)
                if dfn.current_hp == dfn.max_hp and dmg >= dfn.current_hp:
                    if (dfn_it and "タスキ" in dfn_it) or dfn_ab == "がんじょう":
                        dmg = max(0, dfn.current_hp - 1)
                        if dfn_it and "タスキ" in dfn_it:
                            dfn.item = None
                dfn.current_hp = max(0, dfn.current_hp - dmg)

                if effective_item(dfn) == "ふうせん":
                    dfn.item = None

                if not dfn.is_fainted and effective_item(dfn) == "オボンのみ" and dfn.current_hp * 2 <= dfn.max_hp:
                    if atk.ability != "きんちょうかん":
                        heal_amt = max(1, dfn.max_hp // (2 if dfn.ability == "じゅくせい" else 4))
                        dfn.current_hp = min(dfn.max_hp, dfn.current_hp + heal_amt)
                        dfn.item = None

                t1, t2 = def_types_of(dfn)
                if not dfn.is_fainted and effective_item(dfn) == "じゃくてんほけん" and type_effectiveness(db, eff_move_type, t1, t2) >= 2.0:
                    ab.apply_stat_change(dfn, "atk", 2, source=dfn, is_opponent_effect=False)
                    ab.apply_stat_change(dfn, "spa", 2, source=dfn, is_opponent_effect=False)
                    dfn.item = None

                if is_crit and not dfn.is_fainted and dfn.ability == "いかりのつぼ":
                    ab.apply_stat_change(dfn, "atk", 6, source=dfn, is_opponent_effect=False)

                if mv.name in ab.DRAIN_MOVES and not atk.is_fainted:
                    drain_amt = max(1, dmg // 2)
                    if dfn.ability == "ヘドロえき" and atk.ability != "マジックガード":
                        atk.current_hp = max(0, atk.current_hp - drain_amt)
                    else:
                        atk.current_hp = min(atk.max_hp, atk.current_hp + drain_amt)

                if not dfn.is_fainted and dfn.sub_hp <= 0 and atk.ability != "ちからずく" and dfn_ab != "りんぷん" and effective_item(dfn) != "おんみつマント":
                    if mv.name in SECONDARY_STATUS_MOVES:
                        eff_kind, eff_prob = SECONDARY_STATUS_MOVES[mv.name]
                        if rng is not None and rng.random() < eff_prob:
                            if eff_kind == "ひるみ":
                                if dfn_ab != "せいしんりょく":
                                    dfn.flinched_this_turn = True
                                    if dfn.ability == "ふくつのこころ":
                                        ab.apply_stat_change(dfn, "spe", 1, source=dfn, is_opponent_effect=False)
                            elif ab.can_apply_status_ext(db, atk, dfn, eff_kind, fd):
                                dfn.status = eff_kind
                                check_and_consume_lum_berry(dfn)
                    if mv.name in SECONDARY_DROP_MOVES:
                        st_k, st_d, eff_prob = SECONDARY_DROP_MOVES[mv.name]
                        if rng is None or rng.random() < eff_prob:
                            if effective_item(dfn) != "クリアチャーム":
                                ab.apply_stat_change(dfn, st_k, st_d, source=atk, is_opponent_effect=True)

            if mv.name in ab.EXPLOSION_MOVES and not atk.is_fainted:
                atk.current_hp = 0
            elif mv.name in RECOIL_RATIO and not atk.is_fainted and atk.ability not in ("いしあたま", "マジックガード"):
                atk.current_hp = max(0, atk.current_hp - max(1, int(dmg * RECOIL_RATIO[mv.name])))

            if effective_item(atk) and "いのちのたま" in effective_item(atk) and atk.ability not in ("マジックガード", "ちからずく"):
                atk.current_hp = max(0, atk.current_hp - max(1, atk.max_hp // 10))
            if ab.is_contact_move(atk, mv) and dfn.sub_hp <= 0 and effective_item(dfn) and "ゴツゴツ" in effective_item(dfn):
                if atk.ability != "マジックガード" and effective_item(atk) != "パンチグローブ":
                    atk.current_hp = max(0, atk.current_hp - max(1, atk.max_hp // 6))

            if mv.name in SELF_DROP_MOVES and not atk.is_fainted:
                for st_k, st_d in SELF_DROP_MOVES[mv.name].items():
                    ab.apply_stat_change(atk, st_k, st_d, source=atk, is_opponent_effect=False)

            if mv.name == "こうそくスピン" and not atk.is_fainted:
                atk_team.stealth_rock = False
                atk_team.spikes = 0
                atk_team.toxic_spikes = 0
                ab.apply_stat_change(atk, "spe", 1, source=atk, is_opponent_effect=False)

            ab.on_hit_after_damage(db, atk, dfn, atk_team, def_team, mv, eff_move_type, dmg, fd, rng)
            check_and_consume_lum_berry(atk)
            check_and_consume_lum_berry(dfn)

            if dfn.is_fainted:
                ab.on_ko_ability(atk, dfn)

            if not dfn.is_fainted and dfn.sub_hp <= 0:
                if effective_item(dfn) == "レッドカード" and not atk.is_fainted:
                    dfn.item = None
                    if atk.ability not in ("きゅうばん", "ばんけん"):
                        bench = [i for i, m in enumerate(atk_team.members) if i != atk_team.active_idx and not m.is_fainted]
                        if bench:
                            ab.on_switch_out_ability(atk)
                            atk.reset_volatile()
                            atk_team.active_idx = rng.choice(bench) if rng else bench[0]
                            on_switch_in(db, atk_team, def_team, fd)
                elif effective_item(dfn) == "だっしゅつボタン":
                    dfn.item = None
                    nxt = choose_best_bench(db, def_team, atk)
                    if nxt is not None:
                        ab.on_switch_out_ability(dfn)
                        dfn.reset_volatile()
                        def_team.active_idx = nxt
                        on_switch_in(db, def_team, atk_team, fd)
                        phazed_sides.add(1 - side)

            if not dfn.is_fainted and dfn.ability == "ききかいひ" and dfn.current_hp * 2 <= dfn.max_hp and (dfn.current_hp + dmg) * 2 > dfn.max_hp:
                nxt = choose_best_bench(db, def_team, atk)
                if nxt is not None:
                    ab.on_switch_out_ability(dfn)
                    dfn.reset_volatile()
                    def_team.active_idx = nxt
                    on_switch_in(db, def_team, atk_team, fd)
                    phazed_sides.add(1 - side)

            if mv.name in PHAZE_MOVES and not dfn.is_fainted and dfn.sub_hp <= 0 and dfn_ab not in ("きゅうばん", "ばんけん"):
                bench = [i for i, m in enumerate(def_team.members) if i != def_team.active_idx and not m.is_fainted]
                if bench:
                    ab.on_switch_out_ability(dfn)
                    dfn.reset_volatile()
                    def_team.active_idx = rng.choice(bench) if rng else bench[0]
                    on_switch_in(db, def_team, atk_team, fd)
                    phazed_sides.add(1 - side)

            if mv.name in PIVOT_MOVES and not atk.is_fainted:
                nxt = choose_best_bench(db, atk_team, dfn)
                if nxt is not None:
                    ab.on_switch_out_ability(atk)
                    atk.reset_volatile()
                    atk_team.active_idx = nxt
                    on_switch_in(db, atk_team, def_team, fd)

    t_rok, t_gnd, t_stl = tid(db, "いわ"), tid(db, "じめん"), tid(db, "はがね")
    eff_w = ab.effective_weather(pt, ot, fd)
    eff_fd = fd.clone()
    eff_fd.weather = eff_w

    for team in (pt, ot):
        p = team.active
        if p.is_fainted:
            continue
        p.flinched_this_turn = False
        it = effective_item(p)
        if it and "たべのこし" in it:
            p.current_hp = min(p.max_hp, p.current_hp + max(1, p.max_hp // 16))
        elif it == "くろいヘドロ":
            t1, t2 = def_types_of(p)
            if tid(db, "どく") in (t1, t2):
                p.current_hp = min(p.max_hp, p.current_hp + max(1, p.max_hp // 16))
            elif p.ability != "マジックガード":
                p.current_hp = max(0, p.current_hp - max(1, p.max_hp // 8))

        if fd.terrain == "grassy" and is_grounded(db, p):
            p.current_hp = min(p.max_hp, p.current_hp + max(1, p.max_hp // 16))
        if eff_w == "sand" and p.ability not in ("すながくれ", "すなかき", "すなのちから", "マジックガード", "ぼうじん"):
            t1, t2 = def_types_of(p)
            if not any(t in (t1, t2) for t in (t_rok, t_gnd, t_stl)):
                p.current_hp = max(0, p.current_hp - max(1, p.max_hp // 16))

        if p.ability != "マジックガード":
            if p.status == "やけど":
                div = 32 if p.ability == "たいねつ" else 16
                p.current_hp = max(0, p.current_hp - max(1, p.max_hp // div))
            elif p.status == "どく" and p.ability != "ポイズンヒール":
                p.current_hp = max(0, p.current_hp - max(1, p.max_hp // 8))
            elif p.status == "もうどく" and p.ability != "ポイズンヒール":
                p.toxic_counter = min(15, max(1, p.toxic_counter))
                p.current_hp = max(0, p.current_hp - max(1, (p.max_hp * p.toxic_counter) // 16))
                p.toxic_counter += 1

        if p.yawn_turns > 0:
            p.yawn_turns -= 1
            if p.yawn_turns == 0 and ab.can_apply_status_ext(db, None, p, "ねむり", fd):
                p.status = "ねむり"
                p.sleep_turns = rng.randint(2, 3) if rng else 2
                check_and_consume_lum_berry(p)
        if p.taunt_turns > 0:
            p.taunt_turns -= 1
        if p.encore_turns > 0:
            p.encore_turns -= 1
            if p.encore_turns == 0:
                p.encore_move_id = None

        ab.on_turn_end_ability(p, eff_fd, rng)

        if team.reflect_turns > 0:
            team.reflect_turns -= 1
        if team.light_screen_turns > 0:
            team.light_screen_turns -= 1
        if team.aurora_veil_turns > 0:
            team.aurora_veil_turns -= 1
        if team.tailwind_turns > 0:
            team.tailwind_turns -= 1

    if fd.weather_turns > 0:
        fd.weather_turns -= 1
        if fd.weather_turns == 0:
            fd.weather = None
    if fd.terrain_turns > 0:
        fd.terrain_turns -= 1
        if fd.terrain_turns == 0:
            fd.terrain = None
    if fd.trick_room_turns > 0:
        fd.trick_room_turns -= 1

    return pt, ot, fd


# =============================================================================
# 盤面評価・動的枝刈り・終盤深度ブースト・対面読み強化付き探索
# =============================================================================
# =============================================================================
# 3x3 役割・ストッパー温存・タスキ/マルスケ/ばけのかわ・後出し評価（MatchEvaluator.kt 同期）
# =============================================================================
_EVAL_BACKLINE_W = 0.33
_EVAL_NO_ANSWER_W = 0.98
_EVAL_SOLE_STOPPER_W = 0.51
_EVAL_SWEEP_W = 0.55
_EVAL_SWITCH_IN_W = 0.44


def _estimate_entry_hazard_chip_py(db: MasterDB, pokemon: SimPokemon, team: SimTeam) -> float:
    it = effective_item(pokemon)
    if pokemon.ability == "マジックガード" or (it and "ブーツ" in it):
        return 0.0
    t1, t2 = def_types_of(pokemon)
    chip = 0.0
    if team.stealth_rock:
        eff = type_effectiveness(db, tid(db, "いわ"), t1, t2)
        chip += 0.125 * eff
    if team.spikes > 0 and is_grounded(db, pokemon):
        chip += {1: 0.125, 2: 1.0 / 6.0, 3: 0.25}.get(team.spikes, 0.25)
    return min(0.75, chip)


def _compute_offense_profile_py(
    db: MasterDB,
    attacker: SimPokemon,
    defender: SimPokemon,
    field: FieldState,
    atk_team: SimTeam,
    def_team: SimTeam,
) -> Tuple[float, float, bool, bool]:
    best_dmg = 0.0
    best_prio_dmg = 0.0
    has_recovery = False
    has_setup = False
    def_max_hp = float(max(1, defender.max_hp))
    heal_set = globals().get("HEAL_MOVES", ())
    boost_map = globals().get("BOOST_MOVES", {})

    for mv in attacker.moves:
        if mv.name in heal_set:
            has_recovery = True
        if mv.name in boost_map:
            has_setup = True
        eff_code = getattr(mv, "effect_code", "") or ""
        is_status = ("変化" in mv.category) or (mv.power <= 0 and "POWER_SCALE" not in eff_code)
        if is_status:
            continue
        raw_dmg = calc_damage(db, attacker, defender, mv, field, atk_team=atk_team, def_team=def_team)
        acc = min(100, max(1, getattr(mv, "accuracy", 100) or 100)) / 100.0
        charge_factor = 1.0
        if (
            mv.name in ("ソーラービーム", "ソーラーブレード")
            and field.weather != "sun"
            and attacker.ability != "メガソーラー"
            and attacker.charging_move_id != mv.move_id
            and effective_item(attacker) != "パワフルハーブ"
        ):
            charge_factor = 0.5
        ratio = min(1.50, (raw_dmg / def_max_hp) * acc * charge_factor)
        if ratio > best_dmg:
            best_dmg = ratio
        if ab.get_effective_priority(db, attacker, mv) > 0 and ratio > best_prio_dmg:
            best_prio_dmg = ratio

    return best_dmg, best_prio_dmg, has_recovery, has_setup


def _ignores_defense_ability_py(attacker: SimPokemon) -> bool:
    return attacker.ability in ("かたやぶり", "テラボルテージ", "ターボブレイズ")


def _has_intact_disguise_py(attacker: SimPokemon, defender: SimPokemon) -> bool:
    if _ignores_defense_ability_py(attacker) or defender.ability != "ばけのかわ":
        return False
    return not bool(getattr(defender, "disguise_broken", False))


def _has_multiscale_like_py(attacker: SimPokemon, defender: SimPokemon) -> bool:
    if _ignores_defense_ability_py(attacker) or defender.sub_hp > 0:
        return False
    return defender.ability in ("マルチスケイル", "ファントムガード")


def _has_sash_or_sturdy_py(attacker: SimPokemon, defender: SimPokemon) -> bool:
    it = effective_item(defender) or ""
    if "タスキ" in it:
        return True
    return defender.ability == "がんじょう" and not _ignores_defense_ability_py(attacker)


def _resolve_normal_dmg_py(attacker: SimPokemon, defender: SimPokemon, raw_dmg: float) -> float:
    already_halved = (
        defender.current_hp == defender.max_hp
        and defender.sub_hp <= 0
        and _has_multiscale_like_py(attacker, defender)
    )
    return min(2.5, raw_dmg * 2.0) if already_halved else raw_dmg


def _simulate_single_hit_py(
    cur_hp: float,
    cur_full: bool,
    cur_disguise: bool,
    raw_dmg: float,
    normal_dmg: float,
    has_multi: bool,
    has_sash: bool,
) -> Tuple[float, bool, bool]:
    if cur_hp <= 0.005 or raw_dmg <= 0.005:
        return cur_hp, cur_full, cur_disguise
    if cur_disguise:
        return max(0.01, cur_hp - 0.125), False, False
    hit_dmg = (normal_dmg * 0.5) if (has_multi and cur_full) else normal_dmg
    nxt_hp = cur_hp - hit_dmg
    if nxt_hp <= 0.0 and has_sash and cur_full:
        nxt_hp = 0.01
    return max(0.0, nxt_hp), False, False


def _is_one_hit_lethal_py(
    attacker: SimPokemon,
    defender: SimPokemon,
    start_hp: float,
    is_full_hp: bool,
    raw_dmg: float,
) -> bool:
    if raw_dmg <= 0.01 or start_hp <= 0.005:
        return False
    normal_dmg = _resolve_normal_dmg_py(attacker, defender, raw_dmg)
    nxt_hp, _, _ = _simulate_single_hit_py(
        start_hp,
        is_full_hp,
        _has_intact_disguise_py(attacker, defender),
        raw_dmg,
        normal_dmg,
        _has_multiscale_like_py(attacker, defender),
        _has_sash_or_sturdy_py(attacker, defender),
    )
    return nxt_hp <= 0.005


def _simulate_hits_to_ko_py(
    attacker: SimPokemon,
    defender: SimPokemon,
    start_hp: float,
    start_full: bool,
    start_disguise: bool,
    raw_dmg: float,
    defender_has_recovery: bool,
    defender_asleep: bool,
) -> int:
    if start_hp <= 0.005:
        return 0
    if raw_dmg <= 0.01:
        return 8

    normal_dmg = _resolve_normal_dmg_py(attacker, defender, raw_dmg)
    has_multi = _has_multiscale_like_py(attacker, defender)
    has_sash = _has_sash_or_sturdy_py(attacker, defender)

    hp, is_full, disguise = start_hp, start_full, start_disguise
    hits = 0
    while hits < 7 and hp > 0.005:
        hp, is_full, disguise = _simulate_single_hit_py(hp, is_full, disguise, raw_dmg, normal_dmg, has_multi, has_sash)
        hits += 1
    if hp > 0.005:
        hits = 8

    if defender_has_recovery and not defender_asleep and hits >= 2 and normal_dmg < 0.44 and start_hp >= 0.48:
        hits = min(8, hits + 3)
    return hits


def _score_duel_from_states_py(
    ally: SimPokemon,
    enemy: SimPokemon,
    ally_state: Tuple[float, bool, bool],
    enemy_state: Tuple[float, bool, bool],
    p_prof: Tuple[float, float, bool, bool],
    o_prof: Tuple[float, float, bool, bool],
    ally_faster: bool,
    speed_tie: bool,
) -> float:
    a_hp, a_full, a_disg = ally_state
    e_hp, e_full, e_disg = enemy_state
    if a_hp <= 0.005:
        return 0.02
    if e_hp <= 0.005:
        return 0.98

    p_dmg, p_prio, p_rec, _ = p_prof
    o_dmg, o_prio, o_rec, _ = o_prof

    p_prio_kills = False
    if p_prio > 0.01:
        nh, _, _ = _simulate_single_hit_py(
            e_hp, e_full, e_disg,
            p_prio, _resolve_normal_dmg_py(ally, enemy, p_prio),
            _has_multiscale_like_py(ally, enemy), _has_sash_or_sturdy_py(ally, enemy),
        )
        p_prio_kills = nh <= 0.005

    o_prio_kills = False
    if o_prio > 0.01:
        nh, _, _ = _simulate_single_hit_py(
            a_hp, a_full, a_disg,
            o_prio, _resolve_normal_dmg_py(enemy, ally, o_prio),
            _has_multiscale_like_py(enemy, ally), _has_sash_or_sturdy_py(enemy, ally),
        )
        o_prio_kills = nh <= 0.005

    if p_prio_kills and not o_prio_kills:
        return 0.94
    if o_prio_kills and not p_prio_kills:
        return 0.06

    p_asleep = ally.status in ("ねむり", "こおり")
    o_asleep = enemy.status in ("ねむり", "こおり")

    hits_to_ko_e = _simulate_hits_to_ko_py(ally, enemy, e_hp, e_full, e_disg, p_dmg, o_rec, o_asleep)
    hits_to_ko_a = _simulate_hits_to_ko_py(enemy, ally, a_hp, a_full, a_disg, o_dmg, p_rec, p_asleep)
    if p_asleep:
        hits_to_ko_e = min(8, hits_to_ko_e + 2)
    if o_asleep:
        hits_to_ko_a = min(8, hits_to_ko_a + 2)

    p_norm = _resolve_normal_dmg_py(ally, enemy, p_dmg)
    o_norm = _resolve_normal_dmg_py(enemy, ally, o_dmg)
    p_norm_prio = _resolve_normal_dmg_py(ally, enemy, p_prio)
    o_norm_prio = _resolve_normal_dmg_py(enemy, ally, o_prio)

    a_prio_finish = (2 <= hits_to_ko_e <= 6) and p_norm_prio > 0.05 and (not e_disg) and (
        p_norm * (hits_to_ko_e - 1) + p_norm_prio >= e_hp * 0.98
    )
    e_prio_finish = (2 <= hits_to_ko_a <= 6) and o_norm_prio > 0.05 and (not a_disg) and (
        o_norm * (hits_to_ko_a - 1) + o_norm_prio >= a_hp * 0.98
    )

    hits_a_takes = max(0, hits_to_ko_e - 1) if (ally_faster or a_prio_finish) else hits_to_ko_e
    hits_e_takes = max(0, hits_to_ko_a - 1) if ((not ally_faster and not speed_tie) or e_prio_finish) else hits_to_ko_a

    if hits_a_takes < hits_to_ko_a and hits_e_takes >= hits_to_ko_e:
        margin = max(1, min(4, hits_to_ko_a - hits_a_takes))
        hp_left = a_hp if o_norm <= 0.01 else max(0.0, min(1.0, a_hp - o_norm * hits_a_takes))
        return min(0.97, 0.68 + margin * 0.06 + hp_left * 0.14)
    if hits_e_takes < hits_to_ko_e and hits_a_takes >= hits_to_ko_a:
        deficit = max(1, min(4, hits_to_ko_e - hits_e_takes))
        progress = min(0.95, max(0.0, p_norm * (hits_to_ko_a - (0 if ally_faster else 1)) / max(0.05, e_hp)))
        return max(0.03, min(0.36, 0.30 - deficit * 0.05 + progress * 0.10))

    rel = (p_norm / max(0.05, e_hp)) - (o_norm / max(0.05, a_hp))
    return 0.50 + max(-0.14, min(0.14, rel * 0.10))


def _evaluate_role_and_stopper_matrix_py(
    db: MasterDB,
    pt: SimTeam,
    ot: SimTeam,
    field: FieldState,
    active_p_prof: Optional[Tuple[float, float, bool, bool]],
    active_o_prof: Optional[Tuple[float, float, bool, bool]],
) -> float:
    alive_allies = [m for m in pt.members if not m.is_fainted]
    alive_enemies = [m for m in ot.members if not m.is_fainted]
    n_a, n_e = len(alive_allies), len(alive_enemies)
    if n_a == 0 or n_e == 0:
        return 0.0

    trick_room = field.trick_room_turns > 0
    p_tw = 2 if pt.tailwind_turns > 0 else 1
    o_tw = 2 if ot.tailwind_turns > 0 else 1
    a_speeds = [m.eff_speed(field) * p_tw for m in alive_allies]
    e_speeds = [m.eff_speed(field) * o_tw for m in alive_enemies]
    a_haz = [0.0 if (m is pt.active) else _estimate_entry_hazard_chip_py(db, m, pt) for m in alive_allies]
    e_haz = [0.0 if (m is ot.active) else _estimate_entry_hazard_chip_py(db, m, ot) for m in alive_enemies]

    duel_mat = [[0.0] * n_e for _ in range(n_a)]
    sw_mat = [[0.0] * n_e for _ in range(n_a)]
    active_a_idx = -1
    active_e_idx = -1

    for i, ally in enumerate(alive_allies):
        ally_active = ally is pt.active
        if ally_active:
            active_a_idx = i
        a_eff_hp = max(0.0, (ally.current_hp / max(1, ally.max_hp)) - a_haz[i])
        a_full_entry = (ally.current_hp == ally.max_hp) and (a_haz[i] <= 0.0)

        for j, enemy in enumerate(alive_enemies):
            enemy_active = enemy is ot.active
            if enemy_active:
                active_e_idx = j
            e_eff_hp = max(0.0, (enemy.current_hp / max(1, enemy.max_hp)) - e_haz[j])
            e_full_entry = (enemy.current_hp == enemy.max_hp) and (e_haz[j] <= 0.0)

            if ally_active and enemy_active and active_p_prof is not None and active_o_prof is not None:
                p_prof, o_prof = active_p_prof, active_o_prof
            else:
                p_prof = _compute_offense_profile_py(db, ally, enemy, field, pt, ot)
                o_prof = _compute_offense_profile_py(db, enemy, ally, field, ot, pt)

            ally_faster = (a_speeds[i] < e_speeds[j]) if trick_room else (a_speeds[i] > e_speeds[j])
            speed_tie = a_speeds[i] == e_speeds[j]

            a_state = (a_eff_hp, a_full_entry, _has_intact_disguise_py(enemy, ally))
            e_state = (e_eff_hp, e_full_entry, _has_intact_disguise_py(ally, enemy))

            d_score = _score_duel_from_states_py(ally, enemy, a_state, e_state, p_prof, o_prof, ally_faster, speed_tie)
            duel_mat[i][j] = d_score

            if ally_active:
                sw_mat[i][j] = d_score
            else:
                o_dmg = o_prof[0]
                after_hp, after_full, after_disg = _simulate_single_hit_py(
                    a_state[0], a_state[1], a_state[2],
                    o_dmg, _resolve_normal_dmg_py(enemy, ally, o_dmg),
                    _has_multiscale_like_py(enemy, ally), _has_sash_or_sturdy_py(enemy, ally),
                )
                if after_hp <= 0.005:
                    sw_mat[i][j] = 0.03
                else:
                    sw_score = _score_duel_from_states_py(
                        ally, enemy, (after_hp, after_full, after_disg), e_state,
                        p_prof, o_prof, ally_faster, speed_tie,
                    )
                    if o_prof[3] and (not ally_faster) and p_prof[0] < 0.45:
                        sw_score = max(0.05, sw_score - 0.12)
                    sw_mat[i][j] = sw_score

    total = 0.0

    # 1. 相手の各ポケモンに対する回答力（詰み検知＋唯一ストッパー保護＋後出し耐性）
    for j in range(n_e):
        best_s = 0.0
        second_s = 0.0
        best_i = 0
        for i in range(n_a):
            sw_w = 0.30 if (j == active_e_idx and i != active_a_idx) else 0.15
            s = duel_mat[i][j] * (1.0 - sw_w) + sw_mat[i][j] * sw_w
            if s > best_s:
                second_s = best_s
                best_s = s
                best_i = i
            elif s > second_s:
                second_s = s

        if best_s < 0.48:
            deficit = (0.48 - best_s) / 0.48
            total -= _EVAL_NO_ANSWER_W * (0.45 + 0.55 * deficit)
        else:
            total += _EVAL_BACKLINE_W * ((best_s - 0.50) * 1.1)

        if n_a >= 2 and second_s < 0.46:
            dep = max(0.0, min(1.0, (0.46 - second_s) / 0.46))
            st_hp = alive_allies[best_i].current_hp / max(1, alive_allies[best_i].max_hp)
            if best_s >= 0.55:
                total += _EVAL_SOLE_STOPPER_W * dep * (0.35 + 0.65 * st_hp)
            else:
                total -= _EVAL_SOLE_STOPPER_W * dep * 0.90

    # 1b. 現在対面が不利なときの後出し安全度
    if active_a_idx >= 0 and active_e_idx >= 0 and n_a >= 2:
        active_duel = duel_mat[active_a_idx][active_e_idx]
        if active_duel < 0.45:
            best_sw = max(sw_mat[i][active_e_idx] for i in range(n_a) if i != active_a_idx)
            urgency = max(0.0, min(1.0, (0.45 - active_duel) / 0.45))
            if best_sw >= 0.52:
                total += _EVAL_SWITCH_IN_W * urgency * ((best_sw - 0.45) / 0.55)
            else:
                total -= _EVAL_SWITCH_IN_W * urgency * ((0.52 - best_sw) / 0.52)

    # 2. 自分の勝ち筋駒・全抜きエース評価
    for i in range(n_a):
        worst_vs_e = min(duel_mat[i])
        opp_best_ans = max(1.0 - s for s in duel_mat[i])
        a_hp = alive_allies[i].current_hp / max(1, alive_allies[i].max_hp)
        if opp_best_ans < 0.46:
            edge = (0.46 - opp_best_ans) / 0.46
            total += _EVAL_NO_ANSWER_W * 0.72 * (0.40 + 0.60 * edge) * (0.4 + 0.6 * a_hp)
        if n_e >= 2 and worst_vs_e >= 0.60:
            total += _EVAL_SWEEP_W * (0.60 + 0.40 * ((worst_vs_e - 0.60) / 0.40))

    # 3. 相手側の全抜き脅威チェック
    if n_a >= 2:
        for j in range(n_e):
            e_worst_vs_a = min(1.0 - duel_mat[i][j] for i in range(n_a))
            if e_worst_vs_a >= 0.60:
                total -= _EVAL_SWEEP_W * 1.15 * (0.60 + 0.40 * ((e_worst_vs_a - 0.60) / 0.40))

    return total


def evaluate_state(pt: SimTeam, ot: SimTeam, field: FieldState, db: Optional[MasterDB] = None) -> float:
    if ot.is_defeated and not pt.is_defeated:
        return 1000.0
    if pt.is_defeated and not ot.is_defeated:
        return -1000.0

    p_alive = pt.alive_count
    o_alive = ot.alive_count
    p_hp = sum(m.current_hp / max(1, m.max_hp) for m in pt.members)
    o_hp = sum(m.current_hp / max(1, m.max_hp) for m in ot.members)

    p_boost = (pt.active.atk_rank + pt.active.spa_rank + pt.active.spe_rank + pt.active.def_rank + pt.active.spd_rank) * 0.12
    o_boost = (ot.active.atk_rank + ot.active.spa_rank + ot.active.spe_rank + ot.active.def_rank + ot.active.spd_rank) * 0.12

    p_stat = (-0.55 if pt.active.status == "ねむり" else (-0.35 if pt.active.status else 0.0)) + (-0.25 if pt.active.yawn_turns > 0 else 0.0)
    o_stat = (-0.55 if ot.active.status == "ねむり" else (-0.35 if ot.active.status else 0.0)) + (-0.25 if ot.active.yawn_turns > 0 else 0.0)

    o_hazards = (0.35 if ot.stealth_rock else 0.0) + ot.spikes * 0.18 + ot.toxic_spikes * 0.18
    p_hazards = (0.35 if pt.stealth_rock else 0.0) + pt.spikes * 0.18 + pt.toxic_spikes * 0.18
    sub_diff = (0.45 if pt.active.sub_hp > 0 else 0.0) - (0.45 if ot.active.sub_hp > 0 else 0.0)
    ctrl_diff = (0.2 if ot.active.taunt_turns > 0 or ot.active.encore_turns > 0 else 0.0) - (0.2 if pt.active.taunt_turns > 0 or pt.active.encore_turns > 0 else 0.0)
    wall_diff = (
        (0.25 if pt.reflect_turns > 0 or pt.aurora_veil_turns > 0 else 0.0)
        + (0.25 if pt.light_screen_turns > 0 or pt.aurora_veil_turns > 0 else 0.0)
        + (0.25 if pt.tailwind_turns > 0 else 0.0)
        - (0.25 if ot.reflect_turns > 0 or ot.aurora_veil_turns > 0 else 0.0)
        - (0.25 if ot.light_screen_turns > 0 or ot.aurora_veil_turns > 0 else 0.0)
        - (0.25 if ot.tailwind_turns > 0 else 0.0)
    )

    matchup_score = 0.0
    role_matrix_score = 0.0
    if db is not None:
        active_p_prof = None
        active_o_prof = None
        if not pt.active.is_fainted and not ot.active.is_fainted:
            p_hp_ratio = pt.active.current_hp / max(1, pt.active.max_hp)
            o_hp_ratio = ot.active.current_hp / max(1, ot.active.max_hp)

            active_p_prof = _compute_offense_profile_py(db, pt.active, ot.active, field, pt, ot)
            active_o_prof = _compute_offense_profile_py(db, ot.active, pt.active, field, ot, pt)
            p_off = min(1.0, active_p_prof[0])
            o_off = min(1.0, active_o_prof[0])

            p_spe = pt.active.eff_speed(field) * (2 if pt.tailwind_turns > 0 else 1)
            o_spe = ot.active.eff_speed(field) * (2 if ot.tailwind_turns > 0 else 1)
            trick_room = field.trick_room_turns > 0
            p_faster = (p_spe < o_spe) if trick_room else (p_spe > o_spe)
            o_faster = (o_spe < p_spe) if trick_room else (o_spe > p_spe)
            spe_tie = (p_spe == o_spe)

            speed_bonus = 0.18 if p_faster else (-0.18 if o_faster else 0.0)
            eff_p_off = min(p_off, o_hp_ratio * 1.15)
            eff_o_off = min(o_off, p_hp_ratio * 1.15)

            p_full = pt.active.current_hp == pt.active.max_hp
            o_full = ot.active.current_hp == ot.active.max_hp
            p_can_ko = _is_one_hit_lethal_py(pt.active, ot.active, o_hp_ratio, o_full, active_p_prof[0])
            o_can_ko = _is_one_hit_lethal_py(ot.active, pt.active, p_hp_ratio, p_full, active_o_prof[0])
            p_prio_ko = _is_one_hit_lethal_py(pt.active, ot.active, o_hp_ratio, o_full, active_p_prof[1])
            o_prio_ko = _is_one_hit_lethal_py(ot.active, pt.active, p_hp_ratio, p_full, active_o_prof[1])

            if o_prio_ko and not p_prio_ko:
                lethal_delta = -0.80
            elif p_prio_ko and not o_prio_ko:
                lethal_delta = 0.62
            elif o_can_ko and o_faster:
                lethal_delta = -0.80
            elif o_can_ko and spe_tie:
                lethal_delta = -0.55
            elif p_can_ko and p_faster:
                lethal_delta = 0.62
            elif p_can_ko and not o_can_ko and o_off < p_hp_ratio * 0.50:
                lethal_delta = 0.44
            elif o_off >= p_hp_ratio * 0.65 and (o_faster or spe_tie) and not p_can_ko:
                lethal_delta = -0.33
            else:
                lethal_delta = 0.0

            matchup_score = (eff_p_off - eff_o_off) * 0.65 + speed_bonus + lethal_delta

        # 対面プロファイルを再利用して 3x3 役割・ストッパー温存・後出し性能を評価
        role_matrix_score = _evaluate_role_and_stopper_matrix_py(db, pt, ot, field, active_p_prof, active_o_prof)

    return (
        (p_alive - o_alive) * 2.5
        + (p_hp - o_hp) * 1.5
        + matchup_score
        + role_matrix_score
        + (p_boost - o_boost)
        + (p_stat - o_stat)
        + (o_hazards - p_hazards) * max(1, min(o_alive, p_alive)) * 0.4
        + sub_diff
        + ctrl_diff
        + wall_diff
    )


def filter_useless_actions(
    db: MasterDB,
    pt: SimTeam,
    ot: SimTeam,
    field: FieldState,
    actions: List[Tuple[str, int, bool]],
) -> List[Tuple[str, int, bool]]:
    if len(actions) <= 1 or pt.active.is_fainted:
        return actions

    atk = pt.active
    dfn = ot.active
    hp_ratio = atk.current_hp / max(1, atk.max_hp)
    kept: List[Tuple[str, int, bool]] = []

    for a in actions:
        if a[0] != "move":
            kept.append(a)
            continue
        mv = atk.moves[a[1]]
        is_status = ("変化" in mv.category or mv.power <= 0)
        if not is_status:
            if not dfn.is_fainted and calc_damage(db, atk, dfn, mv, field, atk_team=pt, def_team=ot) <= 0:
                continue
            kept.append(a)
            continue

        name = mv.name
        if name == "ステルスロック" and ot.stealth_rock:
            continue
        if name == "まきびし" and ot.spikes >= 3:
            continue
        if name == "どくびし" and ot.toxic_spikes >= 2:
            continue
        if name == "リフレクター" and pt.reflect_turns > 0:
            continue
        if name == "ひかりのかべ" and pt.light_screen_turns > 0:
            continue
        if name == "オーロラベール" and (pt.aurora_veil_turns > 0 or field.weather != "snow"):
            continue
        if name == "おいかぜ" and pt.tailwind_turns > 0:
            continue
        if name in HEAL_MOVES and name != "ねがいごと" and hp_ratio >= 0.88:
            continue
        if name == "みがわり" and (atk.sub_hp > 0 or atk.current_hp <= max(1, atk.max_hp // 4)):
            continue
        if name in BURN_MOVES and not ab.can_apply_status_ext(db, atk, dfn, "やけど", field, name):
            continue
        if name in PARA_MOVES and not ab.can_apply_status_ext(db, atk, dfn, "まひ", field, name):
            continue
        if name in TOXIC_MOVES and not ab.can_apply_status_ext(db, atk, dfn, "もうどく", field, name):
            continue
        if name == "あくび" and (dfn.yawn_turns > 0 or not ab.can_apply_status_ext(db, atk, dfn, "ねむり", field, name)):
            continue
        if name in WEATHER_MOVES and field.weather == WEATHER_MOVES[name] and field.weather_turns >= 2:
            continue
        if name in TERRAIN_MOVES and field.terrain == TERRAIN_MOVES[name] and field.terrain_turns >= 2:
            continue
        kept.append(a)

    return kept if kept else actions


def predict_opp_actions(db: MasterDB, pt: SimTeam, ot: SimTeam, field: FieldState, max_branches: int) -> List[Tuple[Tuple[str, int, bool], float]]:
    raw_acts = ot.legal_actions(db, expand_mega=False, opp_team=pt)
    acts = filter_useless_actions(db, ot, pt, field, raw_acts)
    if not acts:
        return []

    p_best_dmg_ratio = 0.0
    if not pt.active.is_fainted and not ot.active.is_fainted:
        for pmv in pt.active.moves:
            if pmv.power > 0 and "変化" not in pmv.category:
                r = calc_damage(db, pt.active, ot.active, pmv, field, atk_team=pt, def_team=ot) / max(1, ot.active.max_hp)
                if r > p_best_dmg_ratio:
                    p_best_dmg_ratio = r

    o_spe = ot.active.eff_speed(field) * (2 if ot.tailwind_turns > 0 else 1)
    p_spe = pt.active.eff_speed(field) * (2 if pt.tailwind_turns > 0 else 1)
    trick_room = field.trick_room_turns > 0
    opp_faster = (o_spe < p_spe) if trick_room else (o_spe > p_spe)
    opp_is_slower = (o_spe > p_spe) if trick_room else (o_spe < p_spe)
    opp_in_danger = (p_best_dmg_ratio >= 0.75 and opp_is_slower) or (p_best_dmg_ratio >= 1.0)
    opp_safe = p_best_dmg_ratio <= 0.35

    def_types = {t for t in def_types_of(pt.active) if t is not None}
    def_ab = pt.active.ability or ""
    atk_ab = ot.active.ability or ""
    p_hp_ratio = pt.active.current_hp / max(1, pt.active.max_hp)
    p_bench = [m for idx, m in enumerate(pt.members) if idx != pt.active_idx and not m.is_fainted]

    t_fir = tid(db, "ほのお")
    t_ele = tid(db, "でんき")
    t_gnd = tid(db, "じめん")
    t_gra = tid(db, "くさ")
    t_poi = tid(db, "どく")
    t_ste = tid(db, "はがね")
    t_roc = tid(db, "いわ")

    scored = []
    for a in acts:
        if a[0] == "move":
            mv = ot.active.moves[a[1]]
            if "変化" in mv.category or mv.power <= 0:
                hp_ratio = ot.active.current_hp / max(1, ot.active.max_hp)
                if mv.name == "オーロラベール":
                    score = 1.45 if (field.weather == "snow" and ot.aurora_veil_turns <= 0) else 0.0
                elif mv.name in HEAL_MOVES:
                    score = 1.75 if hp_ratio < 0.55 else 0.05
                elif mv.name == "ステルスロック":
                    score = 1.5 if (not pt.stealth_rock and pt.alive_count >= 2) else 0.02
                elif mv.name == "リフレクター":
                    score = 1.40 if (ot.reflect_turns <= 0 and ot.aurora_veil_turns <= 0) else 0.02
                elif mv.name == "ひかりのかべ":
                    score = 1.40 if (ot.light_screen_turns <= 0 and ot.aurora_veil_turns <= 0) else 0.02
                elif mv.name == "まきびし":
                    score = 1.15 if (pt.spikes < 3 and pt.alive_count >= 2) else 0.02
                elif mv.name == "どくびし":
                    score = 1.15 if (pt.toxic_spikes < 2 and pt.alive_count >= 2) else 0.02
                elif mv.name == "あくび":
                    blocked = def_ab in ("ふみん", "やるき") or pt.active.sub_hp > 0
                    score = 1.25 if (not blocked and pt.active.status is None and pt.active.yawn_turns == 0) else 0.0
                elif mv.name == "やどりぎのタネ":
                    score = 1.15 if (t_gra not in def_types and pt.active.sub_hp <= 0) else 0.0
                elif mv.name in ("アンコール", "ちょうはつ"):
                    score = 1.1
                elif mv.name == "バトンタッチ":
                    pos_ranks = sum(max(0, r) for r in (ot.active.atk_rank, ot.active.def_rank, ot.active.spa_rank, ot.active.spd_rank, ot.active.spe_rank))
                    has_bench = any(idx != ot.active_idx and not m.is_fainted for idx, m in enumerate(ot.members))
                    if not has_bench:
                        score = 0.0
                    elif pos_ranks >= 3 or (pos_ranks >= 2 and (ot.active.sub_hp > 0 or hp_ratio <= 0.65 or opp_in_danger)):
                        score = 2.15
                    elif pos_ranks >= 2:
                        score = 1.75
                    elif pos_ranks >= 1 and (ot.active.sub_hp > 0 or hp_ratio <= 0.45 or opp_in_danger):
                        score = 1.55
                    elif ot.active.sub_hp > 0:
                        score = 1.35
                    else:
                        score = 0.10
                elif mv.name == "みがわり":
                    has_baton = any(m.name == "バトンタッチ" for m in ot.active.moves)
                    is_sb = (atk_ab == "かそく")
                    if ot.active.sub_hp <= 0 and (has_baton or is_sb) and hp_ratio > 0.30:
                        score = 1.65 if opp_safe else 1.20
                    elif ot.active.sub_hp <= 0 and hp_ratio > 0.5:
                        score = 1.35 if opp_safe else 0.85
                    else:
                        score = 0.02
                elif mv.name in PROTECT_MOVES:
                    if ot.active.protect_streak > 0:
                        score = 0.02
                    elif atk_ab == "かそく":
                        has_baton = any(m.name == "バトンタッチ" for m in ot.active.moves)
                        if ot.active.spe_rank <= 0 and (has_baton or not opp_faster):
                            score = 1.75
                        elif ot.active.spe_rank == 1 and has_baton and hp_ratio >= 0.40:
                            score = 1.35
                        else:
                            score = 0.85
                    else:
                        score = 0.9
                elif mv.name in BOOST_MOVES:
                    has_baton = any(m.name == "バトンタッチ" for m in ot.active.moves)
                    is_sb = (atk_ab == "かそく")
                    if (has_baton or is_sb) and hp_ratio > 0.45:
                        score = 1.85 if opp_safe else 1.35
                    elif hp_ratio > 0.60:
                        score = 1.55 if opp_safe else 0.85
                    else:
                        score = 0.12
                elif mv.name in (BURN_MOVES | PARA_MOVES | TOXIC_MOVES) or mv.name in ("キノコのほうし", "ねむりごな", "さいみんじゅつ", "うたう"):
                    blocked = pt.active.sub_hp > 0 or pt.active.status is not None
                    if not blocked:
                        if mv.name in BURN_MOVES:
                            blocked = (t_fir in def_types) or def_ab in ("もらいび", "みずのベール")
                        elif mv.name == "でんじは":
                            blocked = (t_gnd in def_types) or (t_ele in def_types) or def_ab in ("ちくでん", "ひらいしん", "でんきエンジン", "じゅうなん")
                        elif mv.name in PARA_MOVES:
                            blocked = (t_ele in def_types) or def_ab == "じゅうなん" or (mv.name == "しびれごな" and (t_gra in def_types or def_ab == "ぼうじん"))
                        elif mv.name in TOXIC_MOVES:
                            blocked = (((t_poi in def_types) or (t_ste in def_types)) and atk_ab != "ふしょく") or def_ab == "めんえき"
                        elif mv.name in ("キノコのほうし", "ねむりごな"):
                            blocked = (t_gra in def_types) or def_ab in ("ぼうじん", "ふみん", "やるき")
                        else:
                            blocked = def_ab in ("ふみん", "やるき")
                    score = 1.05 if not blocked else 0.0
                else:
                    score = 0.35
            else:
                d = calc_damage(db, ot.active, pt.active, mv, field, atk_team=ot, def_team=pt)
                acc = min(100, max(1, getattr(mv, "accuracy", 100) or 100)) / 100.0
                eff_ratio = min(1.35, d / max(1, pt.active.max_hp)) * acc
                can_ko = d >= pt.active.current_hp and d > 0
                prio = getattr(mv, "priority", 0) or 0
                ko_bonus = (0.75 + ((0.08 if opp_faster else 0.38) if prio > 0 else 0.0)) if can_ko else 0.0

                consistency_bonus = 0.0
                if p_bench and (can_ko or p_hp_ratio <= 0.35):
                    avg_bench = sum(
                        min(1.0, calc_damage(db, ot.active, bm, mv, field, atk_team=ot, def_team=pt) / max(1, bm.max_hp))
                        for bm in p_bench
                    ) / len(p_bench)
                    consistency_bonus = avg_bench * acc * 0.60

                score = eff_ratio * 2.1 + ko_bonus + consistency_bonus + 0.15
                if mv.name in PIVOT_MOVES and opp_in_danger:
                    score += 0.95
        else:
            bench_mon = ot.members[a[1]]
            worst_in = 0.0
            for pmv in pt.active.moves:
                if pmv.power > 0 and "変化" not in pmv.category:
                    r = calc_damage(db, pt.active, bench_mon, pmv, field, atk_team=pt, def_team=ot) / max(1, bench_mon.max_hp)
                    if r > worst_in:
                        worst_in = r
            best_out = 0.0
            for bmv in bench_mon.moves:
                if bmv.power > 0 and "変化" not in bmv.category:
                    r = calc_damage(db, bench_mon, pt.active, bmv, field, atk_team=ot, def_team=pt) / max(1, pt.active.max_hp)
                    if r > best_out:
                        best_out = r
            sr_penalty = 0.0
            if ot.stealth_rock and (bench_mon.ability != "マジックガード") and ("ブーツ" not in (effective_item(bench_mon) or "")):
                bt1, bt2 = def_types_of(bench_mon)
                sr_penalty = 0.125 * type_effectiveness(db, t_roc, bt1, bt2)
            eff_in = worst_in + sr_penalty
            threat_bonus = min(0.30, best_out * 0.25)

            if eff_in >= bench_mon.current_hp / max(1, bench_mon.max_hp):
                score = 0.05
            elif opp_in_danger and eff_in < 0.45:
                score = 1.65 + threat_bonus
            elif opp_in_danger and eff_in < 0.70:
                score = 1.15 + threat_bonus * 0.7
            elif eff_in < 0.30 and (bench_mon.current_hp / max(1, bench_mon.max_hp)) > 0.7:
                score = 0.80 + threat_bonus
            else:
                score = 0.30
        scored.append((a, score))

    valid_scored = [(a, s) for a, s in scored if s > 0.03]
    pool = valid_scored if valid_scored else scored
    pool.sort(key=lambda x: x[1], reverse=True)
    top = pool[:max_branches]
    max_s = max(s for _, s in top)
    total = sum(math.exp(s - max_s) for _, s in top)
    return [(a, math.exp(s - max_s) / total) for a, s in top]


def prune_player_actions_for_deep(
    db: MasterDB,
    pt: SimTeam,
    ot: SimTeam,
    field: FieldState,
    actions: List[Tuple[str, int, bool]],
    max_keep: int,
) -> List[Tuple[str, int, bool]]:
    cleaned = filter_useless_actions(db, pt, ot, field, actions)
    if len(cleaned) <= max_keep:
        return cleaned

    scored: List[Tuple[Tuple[str, int, bool], float]] = []
    for a in cleaned:
        nt_p, nt_o, nt_f = step_turn(db, pt, ot, field, a, ("move", 0, False), rng=None)
        scored.append((a, evaluate_state(nt_p, nt_o, nt_f)))

    scored.sort(key=lambda x: x[1], reverse=True)
    return [a for a, _ in scored[:max_keep]]


def _mon_state_key(m: SimPokemon) -> tuple:
    return (
        m.master.pokemon_id,
        m.current_hp,
        m.ability,
        m.item,
        m.atk_rank,
        m.def_rank,
        m.spa_rank,
        m.spd_rank,
        m.spe_rank,
        m.status,
        m.sleep_turns,
        m.toxic_counter,
        m.sub_hp,
        m.protect_streak,
        m.yawn_turns,
        m.taunt_turns,
        m.encore_turns,
        m.encore_move_id,
        m.locked_move_id,
        m.charging_move_id,
        m.has_mega_evolved,
        m.disguise_broken,
        m.booster_used,
    )


def make_state_key(pt: SimTeam, ot: SimTeam, field: FieldState) -> tuple:
    p_key = (
        pt.active_idx,
        pt.used_mega,
        pt.stealth_rock,
        pt.spikes,
        pt.toxic_spikes,
        pt.reflect_turns,
        pt.light_screen_turns,
        pt.aurora_veil_turns,
        pt.tailwind_turns,
        tuple(_mon_state_key(m) for m in pt.members),
    )
    o_key = (
        ot.active_idx,
        ot.used_mega,
        ot.stealth_rock,
        ot.spikes,
        ot.toxic_spikes,
        ot.reflect_turns,
        ot.light_screen_turns,
        ot.aurora_veil_turns,
        ot.tailwind_turns,
        tuple(_mon_state_key(m) for m in ot.members),
    )
    f_key = (
        field.weather,
        field.weather_turns,
        field.terrain,
        field.terrain_turns,
        field.trick_room_turns,
    )
    return (p_key, o_key, f_key)


def _node_upper_bound(ot: SimTeam, remaining_depth: int) -> float:
    # 残り手数より相手残数が多く、かつ設置技による同ターン複数撃破がない場合は非終端上限で抑えられる
    if ot.alive_count > remaining_depth and not ot.stealth_rock and ot.spikes == 0:
        return NON_TERMINAL_V_MAX
    return TERMINAL_V_MAX


def choose_best_action(db: MasterDB, pt: SimTeam, ot: SimTeam, field: FieldState, depth: int) -> Tuple[str, int, bool]:
    raw_actions = pt.legal_actions(db, expand_mega=True, opp_team=ot)
    p_actions = filter_useless_actions(db, pt, ot, field, raw_actions)
    if len(p_actions) <= 1:
        return p_actions[0]

    effective_depth = min(5, depth + 1) if (pt.alive_count + ot.alive_count) <= 4 else depth
    val_cache: Dict[tuple, float] = {}
    eval_cache: Dict[tuple, float] = {}
    opp_cache: Dict[tuple, List[Tuple[Tuple[str, int, bool], float]]] = {}

    opp_dist = predict_opp_actions(db, pt, ot, field, max_branches=4 if effective_depth >= 2 else 5)
    total_opp_prob = sum(prob for _, prob in opp_dist)

    # 深い探索時は1手目の中央値評価で事前ソートし、深度4以上は上位4手に絞る
    if effective_depth >= 2 and len(p_actions) > 2:
        top_oa = opp_dist[0][0]
        p_actions = sorted(
            p_actions,
            key=lambda a: evaluate_state(*step_turn(db, pt, ot, field, a, top_oa, rng=None, roll_mult=0.925)),
            reverse=True,
        )
        if effective_depth >= 4 and len(p_actions) > 4:
            p_actions = p_actions[:4]

    v_upper = _node_upper_bound(ot, effective_depth)
    best_act = p_actions[0]
    best_val = -1e18

    for pa in p_actions:
        exp_val = 0.0
        rem_prob = total_opp_prob
        cut = False
        for oa, prob in opp_dist:
            if best_val > -1e17 and exp_val + rem_prob * v_upper < best_val - 1e-6:
                cut = True
                break

            # 最小(0.85)と最大(1.0)で撃破数が変わる乱数KO圏内のみ5段階展開し、通常時は中央値(0.925)1本で高速化
            merged_outcomes: Dict[tuple, Tuple[SimTeam, SimTeam, FieldState, float]] = {}
            min_p, min_o, min_f = step_turn(db, pt, ot, field, pa, oa, rng=None, roll_mult=0.85)
            max_p, max_o, max_f = step_turn(db, pt, ot, field, pa, oa, rng=None, roll_mult=1.0)
            ko_varies = (min_p.alive_count != max_p.alive_count) or (min_o.alive_count != max_o.alive_count)

            if not ko_varies:
                mid_p, mid_o, mid_f = step_turn(db, pt, ot, field, pa, oa, rng=None, roll_mult=0.925)
                merged_outcomes[make_state_key(mid_p, mid_o, mid_f)] = (mid_p, mid_o, mid_f, 1.0)
            else:
                samples = [
                    (min_p, min_o, min_f),
                    step_turn(db, pt, ot, field, pa, oa, rng=None, roll_mult=0.8875),
                    step_turn(db, pt, ot, field, pa, oa, rng=None, roll_mult=0.925),
                    step_turn(db, pt, ot, field, pa, oa, rng=None, roll_mult=0.9625),
                    (max_p, max_o, max_f),
                ]
                for nt_p, nt_o, nt_f in samples:
                    s_key = make_state_key(nt_p, nt_o, nt_f)
                    prev = merged_outcomes.get(s_key)
                    if prev is None:
                        merged_outcomes[s_key] = (nt_p, nt_o, nt_f, 0.2)
                    else:
                        merged_outcomes[s_key] = (prev[0], prev[1], prev[2], prev[3] + 0.2)

            pair_val = 0.0
            for s_key, (nt_p, nt_o, nt_f, w) in merged_outcomes.items():
                if effective_depth <= 1 or nt_p.is_defeated or nt_o.is_defeated:
                    v = eval_cache.get(s_key)
                    if v is None:
                        v = evaluate_state(nt_p, nt_o, nt_f)
                        eval_cache[s_key] = v
                else:
                    v = best_value_recursive(
                        db,
                        nt_p,
                        nt_o,
                        nt_f,
                        remaining_depth=effective_depth - 1,
                        val_cache=val_cache,
                        eval_cache=eval_cache,
                        opp_cache=opp_cache,
                        state_key=s_key,
                    )
                pair_val += w * v

            exp_val += prob * pair_val
            rem_prob = max(0.0, rem_prob - prob)

        if not cut and exp_val > best_val:
            best_val = exp_val
            best_act = pa
    return best_act


def best_value_recursive(
    db: MasterDB,
    pt: SimTeam,
    ot: SimTeam,
    field: FieldState,
    remaining_depth: int,
    val_cache: Optional[Dict[tuple, float]] = None,
    eval_cache: Optional[Dict[tuple, float]] = None,
    opp_cache: Optional[Dict[tuple, List[Tuple[Tuple[str, int, bool], float]]]] = None,
    state_key: Optional[tuple] = None,
) -> float:
    s_key = state_key if state_key is not None else make_state_key(pt, ot, field)
    if remaining_depth <= 0 or pt.is_defeated or ot.is_defeated:
        if eval_cache is not None:
            v = eval_cache.get(s_key)
            if v is None:
                v = evaluate_state(pt, ot, field)
                eval_cache[s_key] = v
            return v
        return evaluate_state(pt, ot, field)

    cache_key = (s_key, remaining_depth)
    if val_cache is not None:
        cached = val_cache.get(cache_key)
        if cached is not None:
            return cached

    raw_actions = pt.legal_actions(db, expand_mega=False, opp_team=ot)
    if not raw_actions:
        v = evaluate_state(pt, ot, field)
        if val_cache is not None:
            val_cache[cache_key] = v
        return v

    max_p_actions = 3 if remaining_depth >= 3 else 5
    max_o_branches = 2 if remaining_depth >= 3 else 3
    p_actions = prune_player_actions_for_deep(db, pt, ot, field, raw_actions, max_keep=max_p_actions)

    if opp_cache is not None:
        opp_key = (s_key, max_o_branches)
        opp_dist = opp_cache.get(opp_key)
        if opp_dist is None:
            opp_dist = predict_opp_actions(db, pt, ot, field, max_branches=max_o_branches)
            opp_cache[opp_key] = opp_dist
    else:
        opp_dist = predict_opp_actions(db, pt, ot, field, max_branches=max_o_branches)

    total_opp_prob = sum(prob for _, prob in opp_dist)
    v_upper = _node_upper_bound(ot, remaining_depth)
    best_val = -1e18

    for pa in p_actions:
        exp_val = 0.0
        rem_prob = total_opp_prob
        cut = False
        for oa, prob in opp_dist:
            if best_val > -1e17 and exp_val + rem_prob * v_upper < best_val - 1e-6:
                cut = True
                break
            nt_p, nt_o, nt_f = step_turn(db, pt, ot, field, pa, oa, rng=None, roll_mult=0.925)
            exp_val += prob * best_value_recursive(
                db,
                nt_p,
                nt_o,
                nt_f,
                remaining_depth - 1,
                val_cache=val_cache,
                eval_cache=eval_cache,
                opp_cache=opp_cache,
            )
            rem_prob = max(0.0, rem_prob - prob)
        if not cut and exp_val > best_val:
            best_val = exp_val

    if val_cache is not None:
        val_cache[cache_key] = best_val
    return best_val


# =============================================================================
# メタデータ・上位構築ローダー ＆ 6体パーティ生成（制約準拠）
# =============================================================================
@dataclass
class TopTeamEntry:
    team_idx: int
    rank: int
    members: List[SimPokemon]


def weighted_choice(items: List[Tuple[object, float]], rng: random.Random):
    total = sum(max(0.0, w) for _, w in items)
    if total <= 0.0:
        return rng.choice(items)[0]
    r = rng.random() * total
    acc = 0.0
    for obj, w in items:
        acc += max(0.0, w)
        if acc >= r:
            return obj
    return items[-1][0]


def normalize_rate_map_to_percent(raw_map: Dict[str, float], max_total: float = 100.0) -> List[Tuple[str, float]]:
    pairs = [(str(k), float(v)) for k, v in raw_map.items() if float(v) > 0.0]
    if not pairs:
        return []
    pairs.sort(key=lambda x: x[1], reverse=True)
    top10 = pairs[:10]
    max_val = top10[0][1]
    scale = 100.0 if max_val <= 1.05 else 1.0
    converted = [(k, v * scale) for k, v in top10]
    total = sum(v for _, v in converted)
    if total > max_total and total > 0.0:
        factor = max_total / total
        converted = [(k, v * factor) for k, v in converted]
    return converted


def load_meta_priors(meta_path: Path, db: MasterDB) -> Tuple[List[Tuple[PokemonMaster, float]], Dict[int, dict]]:
    if not meta_path.exists():
        return [], {}
    try:
        raw = json.loads(meta_path.read_text(encoding="utf-8"))
    except Exception:
        return [], {}

    weighted_pool: List[Tuple[PokemonMaster, float]] = []
    meta_by_id: Dict[int, dict] = {}
    for entry in raw:
        pid = entry.get("pokemonId")
        pk = db.pokemon_by_id.get(int(pid)) if pid is not None else None
        if pk is None:
            pk = db.pokemon_by_norm.get(norm_name(str(entry.get("pokemonName", ""))))
        if pk is None or pk.name.startswith("メガ"):
            continue
        usage = entry.get("usageRate")
        rank_val = int(entry.get("rank") or 100)
        base_weight = max(0.1, float(usage)) if usage is not None else max(0.5, 120.0 - rank_val)
        # 使用順位に応じた軽い傾斜（1位=1.00倍、50位≒0.72倍、100位≒0.56倍）
        rank_tilt = 1.0 / (1.0 + 0.008 * max(0, rank_val - 1))
        weight = max(0.05, base_weight * rank_tilt)
        meta_by_id[pk.pokemon_id] = entry
        weighted_pool.append((pk, weight))
    return weighted_pool, meta_by_id


def load_top_teams(top_teams_path: Path, db: MasterDB) -> List[TopTeamEntry]:
    if not top_teams_path.exists():
        return []
    try:
        raw = json.loads(top_teams_path.read_text(encoding="utf-8"))
    except Exception:
        return []

    teams: List[TopTeamEntry] = []
    for idx, team_obj in enumerate(raw):
        if isinstance(team_obj, dict):
            members_raw = team_obj.get("members", [])
            rank_val = team_obj.get("rank")
            rank = int(rank_val) if rank_val is not None else (idx + 1)
        else:
            members_raw = team_obj
            rank = idx + 1

        if len(members_raw) < 6:
            continue

        built: List[SimPokemon] = []
        valid_team = True
        for m in members_raw[:6]:
            pk = None
            if m.get("pokemon_id") is not None:
                pk = db.pokemon_by_id.get(int(m["pokemon_id"]))
            if pk is None and m.get("name"):
                pk = db.pokemon_by_norm.get(norm_name(str(m["name"])))
            if pk is None:
                valid_team = False
                break

            ev = m.get("ev") or {}
            ev_total = sum(int(ev.get(k, 0) or 0) for k in ("hp", "atk", "def", "spa", "spd", "spe"))
            nat_name = str(m.get("nature", "")).strip()
            item_name = str(m.get("item") or "").strip()
            raw_moves = [str(x).strip() for x in (m.get("moves") or []) if str(x).strip()]

            # 努力値・性格・持ち物・技構成のいずれかが欠損している構築は除外
            if ev_total <= 0 or not nat_name or not item_name:
                valid_team = False
                break
            if len(raw_moves) < 4 and pk.name not in ("メタモン", "アンノーン"):
                valid_team = False
                break

            nat_up, nat_down = NATURE_TABLE.get(nat_name, (parse_stat_code(m.get("natureUp")), parse_stat_code(m.get("natureDown"))))

            moves: List[MoveMaster] = []
            for mv_name in raw_moves:
                mv = db.move_by_norm.get(norm_name(mv_name))
                if mv:
                    moves.append(mv)
            if not moves:
                valid_team = False
                break

            ability = str(m.get("ability") or (db.ability_name_by_id.get(pk.ability1_id, "") if pk.ability1_id else ""))
            built.append(
                SimPokemon(
                    base_id=pk.pokemon_id,
                    master=pk,
                    ability=ability,
                    item=item_name,
                    moves=moves[:4],
                    ev_hp=ev_to_champions_pts(int(ev.get("hp", 0) or 0)),
                    ev_atk=ev_to_champions_pts(int(ev.get("atk", 0) or 0)),
                    ev_def=ev_to_champions_pts(int(ev.get("def", 0) or 0)),
                    ev_spa=ev_to_champions_pts(int(ev.get("spa", 0) or 0)),
                    ev_spd=ev_to_champions_pts(int(ev.get("spd", 0) or 0)),
                    ev_spe=ev_to_champions_pts(int(ev.get("spe", 0) or 0)),
                    nature_up=nat_up,
                    nature_down=nat_down,
                )
            )
        if valid_team and len(built) == 6:
            teams.append(TopTeamEntry(team_idx=idx, rank=rank, members=built))
    return teams


def _resolve_adb_executable() -> Optional[str]:
    import os
    import shutil

    found = shutil.which("adb")
    if found:
        return found

    candidates: List[Path] = []
    # 1. local.properties の sdk.dir から探索
    lp = Path("local.properties")
    if lp.exists():
        for line in lp.read_text(encoding="utf-8", errors="ignore").splitlines():
            line = line.strip()
            if line.startswith("sdk.dir="):
                raw_sdk = line.split("=", 1)[1].strip().replace(chr(92) * 2, chr(92)).replace(chr(92) + ":", ":")
                candidates.append(Path(raw_sdk) / "platform-tools" / "adb.exe")
                candidates.append(Path(raw_sdk) / "platform-tools" / "adb")

    # 2. 環境変数・既定の Android SDK パスから探索
    for env_k in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        v = os.environ.get(env_k)
        if v:
            candidates.append(Path(v) / "platform-tools" / "adb.exe")
            candidates.append(Path(v) / "platform-tools" / "adb")
    local_app = os.environ.get("LOCALAPPDATA")
    if local_app:
        candidates.append(Path(local_app) / "Android" / "Sdk" / "platform-tools" / "adb.exe")

    for c in candidates:
        if c.exists():
            return str(c)
    return None


def pull_favorite_parties_from_adb(
    dest_path: Path,
    package_name: str = "com.example.pokemonchampionsbattlesupport",
) -> bool:
    adb_exe = _resolve_adb_executable()
    if not adb_exe:
        print("[ADB同期] adb.exe が見つかりません（Android SDK platform-tools を確認してください）")
        return False

    remote_path = f"/sdcard/Android/data/{package_name}/files/favorite_parties.json"
    try:
        res = subprocess.run(
            [adb_exe, "pull", remote_path, str(dest_path)],
            capture_output=True,
            text=True,
            timeout=10,
        )
        if res.returncode == 0 and dest_path.exists():
            print(f"[ADB同期] 端末から {dest_path.name} を取得しました")
            return True
        err_msg = (res.stderr or res.stdout or "").strip().splitlines()
        reason = err_msg[-1] if err_msg else f"exit={res.returncode}"
        print(f"[ADB同期] 取得スキップ ({reason})")
        return False
    except Exception as ex:
        print(f"[ADB同期] 実行エラー: {ex}")
        return False


def load_favorite_parties(fav_path: Path, db: MasterDB) -> List[TopTeamEntry]:
    if not fav_path.exists():
        return []
    try:
        raw = json.loads(fav_path.read_text(encoding="utf-8"))
    except Exception:
        return []

    parties_raw = raw.get("parties", []) if isinstance(raw, dict) else raw
    if not isinstance(parties_raw, list):
        return []

    move_by_id = {m.move_id: m for m in db.move_by_norm.values()}
    teams: List[TopTeamEntry] = []

    for idx, p_obj in enumerate(parties_raw[:5]):
        if not isinstance(p_obj, dict):
            continue
        members_raw = p_obj.get("members", [])
        if not isinstance(members_raw, list) or len(members_raw) < 6:
            continue

        built: List[SimPokemon] = []
        valid_team = True
        for m in members_raw[:6]:
            pk = None
            if m.get("pokemon_id") is not None:
                pk = db.pokemon_by_id.get(int(m["pokemon_id"]))
            if pk is None and m.get("pokemon_name"):
                pk = db.pokemon_by_norm.get(norm_name(str(m["pokemon_name"])))
            if pk is None:
                valid_team = False
                break

            nat_name = str(m.get("nature_name", "")).strip()
            nat_up, nat_down = NATURE_TABLE.get(nat_name, (None, None))
            item_name = str(m.get("item_name") or "").strip() or None
            ability = str(m.get("ability_name") or "").strip()
            if not ability and pk.ability1_id:
                ability = db.ability_name_by_id.get(pk.ability1_id, "")

            moves: List[MoveMaster] = []
            for mv_obj in (m.get("moves") or []):
                mv = None
                if isinstance(mv_obj, dict):
                    if mv_obj.get("move_id") is not None:
                        mv = move_by_id.get(int(mv_obj["move_id"]))
                    if mv is None and mv_obj.get("move_name"):
                        mv = db.move_by_norm.get(norm_name(str(mv_obj["move_name"])))
                elif isinstance(mv_obj, str):
                    mv = db.move_by_norm.get(norm_name(mv_obj))
                if mv is not None and all(x.move_id != mv.move_id for x in moves):
                    moves.append(mv)
            if not moves:
                valid_team = False
                break

            def _pts(val) -> int:
                v = int(val or 0)
                return ev_to_champions_pts(v) if v > 32 else max(0, v)

            built.append(
                SimPokemon(
                    base_id=pk.pokemon_id,
                    master=pk,
                    ability=ability,
                    item=item_name,
                    moves=moves[:4],
                    ev_hp=_pts(m.get("ev_hp", 0)),
                    ev_atk=_pts(m.get("ev_atk", 0)),
                    ev_def=_pts(m.get("ev_def", 0)),
                    ev_spa=_pts(m.get("ev_spa", 0)),
                    ev_spd=_pts(m.get("ev_spd", 0)),
                    ev_spe=_pts(m.get("ev_spe", 0)),
                    nature_up=nat_up,
                    nature_down=nat_down,
                )
            )
        if valid_team and len(built) == 6:
            teams.append(TopTeamEntry(team_idx=idx, rank=-(idx + 1), members=built))
    return teams


def build_pokemon_with_consistency(
    db: MasterDB,
    pk: PokemonMaster,
    meta: Optional[dict],
    force_mega: bool,
    used_items: Set[str],
    rng: random.Random,
) -> SimPokemon:
    is_defensive_species = (pk.base_hp + pk.base_def + pk.base_spd) >= (pk.base_atk + pk.base_spa + pk.base_spe) + 25

    item: Optional[str] = None
    if force_mega and pk.pokemon_id in db.mega_by_base:
        mega_stones = [st for st, _ in db.mega_by_base[pk.pokemon_id] if st not in used_items]
        if not mega_stones:
            mega_stones = [st for st, _ in db.mega_by_base[pk.pokemon_id]]
        if meta and meta.get("itemRates"):
            mega_cands = [(st, float(meta["itemRates"].get(st, 0.0))) for st in mega_stones if float(meta["itemRates"].get(st, 0.0)) > 0]
            if mega_cands:
                item = weighted_choice(mega_cands, rng)
        if item is None and mega_stones:
            item = rng.choice(mega_stones)
    else:
        top10_items_raw = normalize_rate_map_to_percent(meta.get("itemRates", {}), max_total=100.0) if (meta and meta.get("itemRates")) else []
        top10_names = {k for k, _ in top10_items_raw}
        valid_top10: List[Tuple[str, float]] = []
        for k, rate in top10_items_raw:
            if (pk.pokemon_id, k) in db.mega_by_base_item:
                continue
            if k in used_items:
                continue
            valid_top10.append((k, rate))

        top_sum = sum(r for _, r in valid_top10)
        pref_pool = DEFENSIVE_ITEMS if is_defensive_species else OFFENSIVE_ITEMS
        fallback_items = [it for it in pref_pool if it not in top10_names and it not in used_items]
        if not fallback_items:
            fallback_items = [it for it in COMPETITIVE_ITEMS if it not in top10_names and it not in used_items]
        if not fallback_items:
            fallback_items = [it for it in COMPETITIVE_ITEMS if it not in used_items]

        if valid_top10 and (not fallback_items or rng.random() * 100.0 < top_sum):
            item = weighted_choice(valid_top10, rng)
        elif fallback_items:
            item = rng.choice(fallback_items)
        elif valid_top10:
            item = weighted_choice(valid_top10, rng)
        else:
            item = rng.choice(DEFENSIVE_ITEMS if is_defensive_species else OFFENSIVE_ITEMS)

    is_vest = bool(item and "チョッキ" in item)
    is_choice = bool(item and "こだわり" in item)
    is_def_item = bool(item and any(k in item for k in ("たべのこし", "ゴツゴツ", "オボン", "きせき", "ブーツ", "ヘドロ")))

    ev_hp = ev_atk = ev_def = ev_spa = ev_spd = ev_spe = 0
    nat_up = nat_down = None
    picked_from_meta_spread = False
    if meta and meta.get("spreads"):
        spreads_sorted = sorted(meta["spreads"], key=lambda sp: float(sp.get("usageRate", 0.0)), reverse=True)[:10]
        raw_rates = [max(0.0, float(sp.get("usageRate", 0.0))) for sp in spreads_sorted]
        if raw_rates and max(raw_rates) > 0.0:
            scale = 100.0 if max(raw_rates) <= 1.05 else 1.0
            scaled_rates = [r * scale for r in raw_rates]
            spread_sum = min(100.0, sum(scaled_rates))
            if rng.random() * 100.0 < spread_sum:
                sp = weighted_choice(list(zip(spreads_sorted, scaled_rates)), rng)
                ev = sp.get("ev", {})
                ev_hp = ev_to_champions_pts(int(ev.get("hp", 0)))
                ev_atk = ev_to_champions_pts(int(ev.get("atk", 0)))
                ev_def = ev_to_champions_pts(int(ev.get("def", 0)))
                ev_spa = ev_to_champions_pts(int(ev.get("spa", 0)))
                ev_spd = ev_to_champions_pts(int(ev.get("spd", 0)))
                ev_spe = ev_to_champions_pts(int(ev.get("spe", 0)))
                nat_up = parse_stat_code(sp.get("natureUp"))
                nat_down = parse_stat_code(sp.get("natureDown"))
                picked_from_meta_spread = True

    if not picked_from_meta_spread:
        is_phys = pk.base_atk >= pk.base_spa
        if is_defensive_species or is_def_item:
            ev_hp = 32
            if pk.base_def >= pk.base_spd:
                ev_def, ev_spd = 32, 2
                nat_up, nat_down = "def", ("spa" if is_phys else "atk")
            else:
                ev_spd, ev_def = 32, 2
                nat_up, nat_down = "spd", ("spa" if is_phys else "atk")
        else:
            if rng.random() < 0.70:
                ev_hp, ev_spe = 2, 32
                if is_phys:
                    ev_atk = 32
                    nat_up, nat_down = ("spe", "spa") if rng.random() < 0.5 else ("atk", "spa")
                else:
                    ev_spa = 32
                    nat_up, nat_down = ("spe", "atk") if rng.random() < 0.5 else ("spa", "atk")
            else:
                ev_hp, ev_spe = 32, 2
                if is_phys:
                    ev_atk, nat_up, nat_down = 32, "atk", "spa"
                else:
                    ev_spa, nat_up, nat_down = 32, "spa", "atk"

    ability = db.ability_name_by_id.get(pk.ability1_id, "") if pk.ability1_id else ""
    if meta and meta.get("abilityRates"):
        ab_cands = normalize_rate_map_to_percent(meta["abilityRates"], max_total=100.0)
        if ab_cands:
            ability = weighted_choice(ab_cands, rng)

    moves: List[MoveMaster] = []
    picked_ids: Set[int] = set()
    top10_move_ids: Set[int] = set()

    top10_mv_pool: List[Tuple[MoveMaster, float]] = []
    if meta and meta.get("moveRates"):
        top10_raw = normalize_rate_map_to_percent(meta["moveRates"], max_total=400.0)
        for mv_name, rate in top10_raw:
            mv = db.move_by_norm.get(norm_name(mv_name))
            if mv is None:
                continue
            top10_move_ids.add(mv.move_id)
            is_status = ("変化" in mv.category or mv.power <= 0)
            if mv.name in TRICK_MOVES:
                if not is_choice:
                    continue
            elif (is_vest or is_choice) and is_status:
                continue
            top10_mv_pool.append((mv, rate))

    learned = db.pokemon_moves.get(pk.pokemon_id, [])
    all_learned = [db.move_by_id[mid] for mid in learned if mid in db.move_by_id]
    is_phys_mon = (ev_atk >= ev_spa) if (ev_atk != ev_spa) else (pk.base_atk >= pk.base_spa)
    pref_cat = "物理" if is_phys_mon else "特殊"

    other_viable_moves: List[MoveMaster] = []
    for mv in all_learned:
        if mv.move_id in top10_move_ids:
            continue
        is_status = ("変化" in mv.category or mv.power <= 0)
        if is_status:
            if mv.name in TRICK_MOVES:
                if is_choice:
                    other_viable_moves.append(mv)
            elif not (is_vest or is_choice) and mv.name in USEFUL_STATUS_MOVES:
                other_viable_moves.append(mv)
        else:
            if (mv.power >= 60 or mv.priority > 0 or mv.name in PIVOT_MOVES) and (pref_cat in mv.category or mv.priority > 0 or mv.power >= 80):
                other_viable_moves.append(mv)

    top10_total_rate = sum(w for _, w in top10_mv_pool)
    rem_other_rate = max(0.0, 400.0 - top10_total_rate)

    avail_top10 = list(top10_mv_pool)
    avail_other = list(other_viable_moves)
    rng.shuffle(avail_other)

    while len(moves) < 4 and (avail_top10 or avail_other):
        cur_top_sum = sum(w for _, w in avail_top10)
        cur_other_weight = rem_other_rate if avail_other else 0.0
        total_w = cur_top_sum + cur_other_weight
        if total_w <= 0.0:
            break
        if avail_top10 and (not avail_other or rng.random() * total_w < cur_top_sum):
            chosen_mv = weighted_choice(avail_top10, rng)
            avail_top10 = [(m, w) for m, w in avail_top10 if m.move_id != chosen_mv.move_id]
        else:
            chosen_mv = avail_other.pop()
        if chosen_mv.move_id not in picked_ids:
            moves.append(chosen_mv)
            picked_ids.add(chosen_mv.move_id)

    if len(moves) < 4:
        stab_types = {pk.type1_id, pk.type2_id}
        stab = sorted(
            [m for m in all_learned if m.move_id not in picked_ids and m.type_id in stab_types and m.power >= 50 and pref_cat in m.category],
            key=lambda m: m.power,
            reverse=True,
        )
        for m in stab:
            if len(moves) >= 4:
                break
            moves.append(m)
            picked_ids.add(m.move_id)

        cov = [m for m in all_learned if m.move_id not in picked_ids and m.power >= 50]
        rng.shuffle(cov)
        for m in cov:
            if len(moves) >= 4:
                break
            moves.append(m)
            picked_ids.add(m.move_id)

        if not moves:
            moves = [m for m in all_learned if m.power > 0][:4] or list(db.move_by_id.values())[:4]

    return SimPokemon(
        base_id=pk.pokemon_id,
        master=pk,
        ability=ability,
        item=item,
        moves=moves[:4],
        ev_hp=ev_hp,
        ev_atk=ev_atk,
        ev_def=ev_def,
        ev_spa=ev_spa,
        ev_spd=ev_spd,
        ev_spe=ev_spe,
        nature_up=nat_up,
        nature_down=nat_down,
    )


def get_max_type_overlap(roster: List[SimPokemon]) -> Tuple[int, Optional[int], List[int]]:
    type_members: Dict[int, List[int]] = {}
    for idx, mon in enumerate(roster):
        types = {mon.master.type1_id}
        if mon.master.type2_id is not None:
            types.add(mon.master.type2_id)
        for t in types:
            type_members.setdefault(t, []).append(idx)
    if not type_members:
        return 0, None, []
    max_t, idxs = max(type_members.items(), key=lambda kv: len(kv[1]))
    return len(idxs), max_t, idxs


def _teammate_bonus_multiplier(
    cand_name: str,
    existing_roster: List[SimPokemon],
    meta_by_id: Dict[int, dict],
    max_bonus: float = 1.35,
) -> float:
    if not existing_roster:
        return 1.0
    cand_norm = norm_name(cand_name)
    cand_species = species_key(cand_name)
    mult = 1.0
    for member in existing_roster:
        m_meta = meta_by_id.get(member.master.pokemon_id)
        if not m_meta:
            continue
        top_mates = m_meta.get("topTeammates") or []
        mate_rates = m_meta.get("teammateRates") or {}
        matched_rank = None
        matched_key = None
        for idx_m, mate_name in enumerate(top_mates[:10], start=1):
            if norm_name(mate_name) == cand_norm or species_key(mate_name) == cand_species:
                matched_rank = idx_m
                matched_key = mate_name
                break
        if matched_rank is not None:
            base_bonus = max(1.01, 1.11 - 0.01 * matched_rank)
            rate_val = mate_rates.get(matched_key)
            if isinstance(rate_val, (int, float)) and rate_val > 0:
                # 採用率が高いほど最大+0.02の微調整
                base_bonus += min(0.02, float(rate_val) / 100.0 * 0.04)
            mult *= base_bonus
            if mult >= max_bonus:
                return max_bonus
    return min(mult, max_bonus)


def generate_usage_roster6(
    db: MasterDB,
    all_pool: List[PokemonMaster],
    meta_pool: List[Tuple[PokemonMaster, float]],
    meta_by_id: Dict[int, dict],
    rng: random.Random,
) -> List[SimPokemon]:
    base_pool = meta_pool if meta_pool else [(p, 1.0) for p in all_pool]
    mega_pool = [(p, w) for p, w in base_pool if p.pokemon_id in db.mega_by_base]
    if not mega_pool:
        mega_pool = [(p, 1.0) for p in all_pool if p.pokemon_id in db.mega_by_base]

    unique_mega_species = len({species_key(p.name) for p, _ in mega_pool})
    target_megas = min(int(weighted_choice(MEGA_COUNT_WEIGHTS, rng)), unique_mega_species, 4)

    def pick_species(
        pool: List[Tuple[PokemonMaster, float]],
        used_species: Set[str],
        existing_roster: List[SimPokemon],
    ) -> PokemonMaster:
        candidates = [(p, w) for p, w in pool if species_key(p.name) not in used_species]
        if not candidates:
            candidates = [(p, w) for p, w in all_pool_weights(all_pool) if species_key(p.name) not in used_species]
        if not candidates:
            return rng.choice(all_pool)

        if not existing_roster:
            return weighted_choice(candidates, rng)

        adjusted = [
            (
                p,
                w * _teammate_bonus_multiplier(
                    cand_name=p.name,
                    existing_roster=existing_roster,
                    meta_by_id=meta_by_id,
                    max_bonus=1.35,
                ),
            )
            for p, w in candidates
        ]
        return weighted_choice(adjusted, rng)

    def all_pool_weights(pool_list: List[PokemonMaster]) -> List[Tuple[PokemonMaster, float]]:
        return [(p, 1.0) for p in pool_list]

    roster: List[SimPokemon] = []
    mega_flags: List[bool] = []
    used_species: Set[str] = set()
    used_items: Set[str] = set()

    for slot in range(6):
        is_mega_slot = slot < target_megas
        pk = pick_species(mega_pool if is_mega_slot else base_pool, used_species, roster)
        used_species.add(species_key(pk.name))
        mon = build_pokemon_with_consistency(
            db=db,
            pk=pk,
            meta=meta_by_id.get(pk.pokemon_id),
            force_mega=is_mega_slot,
            used_items=used_items,
            rng=rng,
        )
        if mon.item:
            used_items.add(mon.item)
        roster.append(mon)
        mega_flags.append(is_mega_slot)

    best_roster = list(roster)
    best_overlap = 7

    for _ in range(30):
        max_cnt, _, overlap_idxs = get_max_type_overlap(roster)
        if max_cnt < best_overlap:
            best_overlap = max_cnt
            best_roster = list(roster)

        allow_prob = TYPE_OVERLAP_ALLOW_PROB.get(max_cnt, 0.0)
        if rng.random() < allow_prob:
            return roster

        replace_idx = rng.choice(overlap_idxs)
        is_mega_slot = mega_flags[replace_idx]

        other_roster = [m for i, m in enumerate(roster) if i != replace_idx]
        other_species = {species_key(m.master.name) for m in other_roster}
        other_items = {m.item for m in other_roster if m.item}
        exclude_species = set(other_species)
        exclude_species.add(species_key(roster[replace_idx].master.name))

        new_pk = pick_species(mega_pool if is_mega_slot else base_pool, exclude_species, other_roster)
        new_mon = build_pokemon_with_consistency(
            db=db,
            pk=new_pk,
            meta=meta_by_id.get(new_pk.pokemon_id),
            force_mega=is_mega_slot,
            used_items=other_items,
            rng=rng,
        )
        roster[replace_idx] = new_mon

    return best_roster


def score_lead_aptitude(mon: SimPokemon) -> float:
    mv_names = {m.name for m in mon.moves}
    item = mon.item or ""
    score = 0.0
    if mv_names & HAZARD_MOVES:
        score += 0.45
    if mv_names & SCREEN_MOVES or "トリックルーム" in mv_names:
        score += 0.35
    if "あくび" in mv_names:
        score += 0.25
    if mv_names & PIVOT_MOVES:
        score += 0.25
    if "タスキ" in item or "スカーフ" in item:
        score += 0.30
    if mon.ability in ("いかく", "すなおこし", "あめふらし", "ひでり", "ゆきふらし", "エレキメイカー", "グラスメイカー", "サイコメイカー", "ミストメイカー", "ダウンロード", "とくじょう"):
        score += 0.20
    if mv_names & set(BOOST_MOVES.keys()) and "タスキ" not in item:
        score -= 0.12
    return score


# =============================================================================
# 型非公開（クローズドシート）観測・不完全情報ビュー生成
# =============================================================================
ENTRY_REVEAL_ABILITIES = {
    "すなおこし", "あめふらし", "ひでり", "ゆきふらし",
    "エレキメイカー", "グラスメイカー", "サイコメイカー", "ミストメイカー",
    "いかく", "ダウンロード", "かたやぶり", "テラボルテージ", "ターボブレイズ",
    "プレッシャー", "バリアフリー", "きみょうなくすり", "トレース",
    "こだいかっせい", "クォークチャージ", "ひひいろのこどう", "ハドロンエンジン",
    "わざわいのつるぎ", "わざわいのたま", "わざわいのうつわ", "わざわいのおふだ",
    "スロースタート", "おみとおし", "きんちょうかん", "エアロック", "ノーてんき",
    "かわりもの", "ふとうのけん", "ふくつのたて", "おもてなし", "ばんけん",
}


from dataclasses import field as _dc_field


@dataclass
class SideObservation:
    opp_belief_roster6: List[SimPokemon]
    opp_predicted_order: List[int]
    revealed_slots: Set[int] = _dc_field(default_factory=set)
    revealed_moves: Dict[int, List[int]] = _dc_field(default_factory=dict)
    revealed_items: Dict[int, Optional[str]] = _dc_field(default_factory=dict)
    revealed_abilities: Dict[int, str] = _dc_field(default_factory=dict)
    belief_by_base_id: Dict[int, SimPokemon] = _dc_field(default_factory=dict)
    moves_since_switch_in: Dict[int, Set[int]] = _dc_field(default_factory=dict)
    last_move_since_switch_in: Dict[int, int] = _dc_field(default_factory=dict)
    not_choice_slots: Set[int] = _dc_field(default_factory=set)
    not_vest_slots: Set[int] = _dc_field(default_factory=set)
    consumed_items: Dict[int, str] = _dc_field(default_factory=dict)
    ruled_out_items: Dict[int, Set[str]] = _dc_field(default_factory=dict)
    meta_by_id: Dict[int, dict] = _dc_field(default_factory=dict)

    def __post_init__(self) -> None:
        for m in self.opp_belief_roster6:
            if m.base_id not in self.belief_by_base_id:
                self.belief_by_base_id[m.base_id] = m


def build_belief_roster(
    db: MasterDB,
    real_roster6: List[SimPokemon],
    meta_by_id: Dict[int, dict],
    rng: random.Random,
) -> List[SimPokemon]:
    """相手パーティ6体の種族・タイプのみを見て、使用率ベースの事前想定型6体を生成する。"""
    used_items: Set[str] = set()
    beliefs: List[SimPokemon] = []
    mega_assigned = False
    for mon in real_roster6:
        base_pk = db.pokemon_by_id.get(mon.base_id, mon.master)
        meta = meta_by_id.get(base_pk.pokemon_id)
        can_mega = (base_pk.pokemon_id in db.mega_by_base) and not mega_assigned
        force_mega = False
        if can_mega and meta and meta.get("itemRates"):
            top_item = max(meta["itemRates"].items(), key=lambda kv: float(kv[1]))[0]
            if "ナイト" in top_item:
                force_mega = True
        b = build_pokemon_with_consistency(db, base_pk, meta, force_mega, used_items, rng)
        if b.item:
            used_items.add(b.item)
            if "ナイト" in b.item:
                mega_assigned = True
        beliefs.append(b)
    return beliefs


_OBS_DRAIN_KEYWORDS = (
    "ドレイン", "きゅうけつ", "ウッドホーン", "パラボラチャージ",
    "シャカシャカほう", "すいとる", "ゆめくい", "デスウイング", "むねんのつるぎ",
)
_OBS_VARIABLE_OR_MULTI_MOVES = {
    "はたきおとす", "アクロバット", "たたりめ", "しおふき", "ふんか", "きしかいせい", "じたばた",
    "くさむすび", "けたぐり", "ヘビーボンバー", "ヒートスタンプ", "ジャイロボール", "エレキボール",
    "ウェザーボール", "アシストパワー", "つけあがる", "ふんどのこぶし", "おはかまいり",
    "トリプルアクセル", "すいりゅうれんだ", "タネマシンガン", "つららばり", "ロックブラスト",
    "ミサイルばり", "スケイルショット", "ダブルウイング", "ドラゴンアロー", "ネズミざん",
    "ナイトヘッド", "ちきゅうなげ", "いかりのまえば", "カタストロフィ", "カウンター", "ミラーコート", "メタルバースト",
}


def _is_drain_move_name(name: str) -> bool:
    return any(k in name for k in _OBS_DRAIN_KEYWORDS)


def _rule_out_obs_item(obs: SideObservation, idx: int, item_name: str) -> None:
    if obs.revealed_items.get(idx) == item_name or obs.consumed_items.get(idx) == item_name:
        return
    obs.ruled_out_items.setdefault(idx, set()).add(item_name)


def observe_active_entry(obs: SideObservation, opp_team: SimTeam) -> None:
    """場に出ている相手スロットの登場時公開情報と未発動否定証拠を記録する。"""
    idx = opp_team.active_idx
    if idx < 0 or idx >= len(opp_team.members):
        return
    obs.revealed_slots.add(idx)
    mon = opp_team.members[idx]
    if mon.ability in ENTRY_REVEAL_ABILITIES or mon.has_mega_evolved:
        obs.revealed_abilities[idx] = mon.ability
    if effective_item(mon) == "ふうせん":
        obs.revealed_items[idx] = "ふうせん"
        obs.ruled_out_items.get(idx, set()).discard("ふうせん")
    elif idx not in obs.revealed_items and idx not in obs.consumed_items:
        _rule_out_obs_item(obs, idx, "ふうせん")

    if mon.booster_used:
        obs.revealed_items[idx] = None
        obs.consumed_items[idx] = "ブーストエナジー"
        obs.ruled_out_items.get(idx, set()).discard("ブーストエナジー")
    elif idx not in obs.revealed_items and idx not in obs.consumed_items:
        _rule_out_obs_item(obs, idx, "ブーストエナジー")

    if mon.has_mega_evolved:
        obs.revealed_items[idx] = mon.item


def observe_after_turn(
    obs: SideObservation,
    opp_before: SimTeam,
    opp_after: SimTeam,
    opp_action: Tuple[str, int, bool],
    my_before: SimTeam,
    my_after: SimTeam,
    my_action: Optional[Tuple[str, int, bool]] = None,
    field: Optional[FieldState] = None,
    db: Optional[MasterDB] = None,
) -> None:
    """1ターン経過後に視認できる相手情報・否定証拠のみを観測記録へ反映する。"""
    prev_idx = opp_before.active_idx
    if 0 <= prev_idx < len(opp_after.members):
        obs.revealed_slots.add(prev_idx)
    if opp_action[0] == "switch" and 0 <= opp_action[1] < len(opp_after.members):
        obs.revealed_slots.add(opp_action[1])
    observe_active_entry(obs, opp_after)

    switched_in_opp = (opp_action[0] == "switch" or opp_after.active_idx != prev_idx)
    opp_used_mv: Optional[MoveMaster] = None
    opp_mv_executed = False

    my_used_mv: Optional[MoveMaster] = None
    if my_action is not None and my_action[0] == "move":
        m_act_mon = my_before.active
        if 0 <= my_action[1] < len(m_act_mon.moves):
            my_used_mv = m_act_mon.moves[my_action[1]]

    # 実際に発動した技のみ記録（まひ・ねむり・ひるみ・行動前ひんし時は未公開を維持）
    if opp_action[0] == "move" and 0 <= prev_idx < len(opp_before.members):
        mv_idx = opp_action[1]
        b_mon = opp_before.members[prev_idx]
        a_mon = opp_after.members[prev_idx]
        if 0 <= mv_idx < len(b_mon.moves):
            mv = b_mon.moves[mv_idx]
            opp_used_mv = mv
            pivot_switched = (
                (mv.name in PIVOT_MOVES or mv.name == "バトンタッチ")
                and opp_after.active_idx != prev_idx
                and not a_mon.is_fainted
            )
            if a_mon.last_move_id == mv.move_id or pivot_switched:
                opp_mv_executed = True
                mv_list = obs.revealed_moves.setdefault(prev_idx, [])
                if mv.move_id not in mv_list:
                    mv_list.append(mv.move_id)
                stay_moves = obs.moves_since_switch_in.setdefault(prev_idx, set())
                stay_moves.add(mv.move_id)
                obs.last_move_since_switch_in[prev_idx] = mv.move_id
                if len(stay_moves) >= 2:
                    obs.not_choice_slots.add(prev_idx)
                    obs.ruled_out_items.setdefault(prev_idx, set()).update(
                        {"こだわりハチマキ", "こだわりメガネ", "こだわりスカーフ"}
                    )
                if "変化" in mv.category or mv.power <= 0:
                    obs.not_vest_slots.add(prev_idx)
                    _rule_out_obs_item(obs, prev_idx, "とつげきチョッキ")
                if mv.power > 0 and "変化" not in mv.category:
                    my_took_hit = (
                        my_after.active.current_hp < my_before.active.current_hp
                        or (my_before.active.sub_hp > 0 and my_after.active.sub_hp < my_before.active.sub_hp)
                    )
                    ignores_orb = b_mon.ability in ("ちからずく", "マジックガード")
                    if b_mon.item == "いのちのたま" and a_mon.item == "いのちのたま" and not ignores_orb and my_took_hit:
                        obs.revealed_items[prev_idx] = "いのちのたま"
                        obs.ruled_out_items.get(prev_idx, set()).discard("いのちのたま")
                    elif my_took_hit and not ignores_orb and not _is_drain_move_name(mv.name):
                        _rule_out_obs_item(obs, prev_idx, "いのちのたま")

                    # 被ダメージ下限割れによるこだわりハチマキ/メガネ否定
                    if (
                        db is not None
                        and field is not None
                        and my_action is not None
                        and my_action[0] == "move"
                        and my_after.active_idx == my_before.active_idx
                        and not my_after.active.is_fainted
                        and my_after.active.current_hp > 1
                        and my_after.active.current_hp < my_before.active.current_hp
                        and my_before.active.sub_hp == 0
                        and my_before.active.disguise_broken == my_after.active.disguise_broken
                        and mv.name not in _OBS_VARIABLE_OR_MULTI_MOVES
                        and not _is_drain_move_name(mv.name)
                        and b_mon.master.name not in ("レジギガス", "アーケオス")
                        and prev_idx not in obs.revealed_items
                        and prev_idx not in obs.consumed_items
                    ):
                        my_healed = (
                            effective_item(my_after.active) in ("たべのこし", "くろいヘドロ", "オボンのみ")
                            or field.terrain == "grassy"
                            or (my_used_mv is not None and (my_used_mv.name in HEAL_MOVES or _is_drain_move_name(my_used_mv.name)))
                        )
                        if not my_healed:
                            is_phys = "物理" in mv.category
                            choice_item = "こだわりハチマキ" if is_phys else "こだわりメガネ"
                            probe = b_mon.clone()
                            probe.ev_atk = 0
                            probe.ev_spa = 0
                            probe.nature_up = None
                            probe.nature_down = "atk" if is_phys else "spa"
                            probe.ability = ""
                            probe.item = choice_item
                            est_choice = calc_damage(db, probe, my_before.active, mv, field, atk_team=opp_before, def_team=my_before)
                            obs_loss = my_before.active.current_hp - my_after.active.current_hp
                            if est_choice > 0 and obs_loss < int(est_choice * 0.80) - 2:
                                _rule_out_obs_item(obs, prev_idx, choice_item)

            # 同優先度・非トリックルーム下で相手が行動前にひんし（＝確実に後攻）した場合のスカーフ下限割れ否定
            if (
                not opp_mv_executed
                and a_mon.is_fainted
                and not b_mon.is_fainted
                and b_mon.status not in ("まひ", "ねむり", "こおり")
                and my_used_mv is not None
                and (getattr(my_used_mv, "priority", 0) or 0) == (getattr(mv, "priority", 0) or 0)
                and (field is None or field.trick_room_turns <= 0)
                and prev_idx not in obs.revealed_items
                and prev_idx not in obs.consumed_items
            ):
                my_eff_spe = my_before.active.eff_speed(field if field is not None else FieldState())
                min_raw_spe = calc_stat(b_mon.master.base_spe, 0, False, 0.9)
                _spe_rm = (2.0 + b_mon.spe_rank) / 2.0 if b_mon.spe_rank >= 0 else 2.0 / (2.0 - b_mon.spe_rank)
                min_scarf_spe = int(min_raw_spe * _spe_rm * (2.0 if opp_before.tailwind_turns > 0 else 1.0) * 1.5)
                if min_scarf_spe > my_eff_spe + 2:
                    _rule_out_obs_item(obs, prev_idx, "こだわりスカーフ")

        if opp_action[2] and a_mon.has_mega_evolved:
            obs.revealed_items[prev_idx] = a_mon.item
            obs.revealed_abilities[prev_idx] = a_mon.ability

    # 交代が発生した場合は引っ込んだ枠・出た枠それぞれの居座り技履歴をリセット＋設置技ブーツ判定
    if switched_in_opp:
        obs.moves_since_switch_in.pop(prev_idx, None)
        obs.last_move_since_switch_in.pop(prev_idx, None)
        obs.moves_since_switch_in.pop(opp_after.active_idx, None)
        obs.last_move_since_switch_in.pop(opp_after.active_idx, None)

        new_idx = opp_after.active_idx
        if 0 <= new_idx < len(opp_after.members) and opp_after.stealth_rock:
            a_in = opp_after.members[new_idx]
            if not a_in.is_fainted and a_in.ability != "マジックガード":
                if effective_item(a_in) == "あつぞこブーツ":
                    obs.revealed_items[new_idx] = "あつぞこブーツ"
                    obs.ruled_out_items.get(new_idx, set()).discard("あつぞこブーツ")
                elif new_idx not in obs.revealed_items and new_idx not in obs.consumed_items:
                    _rule_out_obs_item(obs, new_idx, "あつぞこブーツ")

    # 登場済みスロットの持ち物消費・継続発動・特性発動・否定証拠を検知
    for idx in list(obs.revealed_slots):
        if idx >= len(opp_before.members) or idx >= len(opp_after.members):
            continue
        b_mon = opp_before.members[idx]
        a_mon = opp_after.members[idx]
        if b_mon.item is not None and a_mon.item is None:
            obs.consumed_items[idx] = b_mon.item
            obs.revealed_items[idx] = None
            obs.ruled_out_items.get(idx, set()).discard(b_mon.item)
        if a_mon.has_mega_evolved:
            obs.revealed_items[idx] = a_mon.item
            obs.revealed_abilities[idx] = a_mon.ability
        if a_mon.disguise_broken and not b_mon.disguise_broken:
            obs.revealed_abilities[idx] = a_mon.ability
        if getattr(a_mon, "_flash_fire_boost", False) or getattr(a_mon, "_protean_used", False):
            obs.revealed_abilities[idx] = a_mon.ability
        if a_mon.item in ("たべのこし", "くろいヘドロ") and not a_mon.is_fainted:
            if a_mon.current_hp < a_mon.max_hp or b_mon.current_hp < b_mon.max_hp:
                obs.revealed_items[idx] = a_mon.item
                obs.ruled_out_items.get(idx, set()).discard(a_mon.item)
        elif (
            idx == opp_after.active_idx
            and not a_mon.is_fainted
            and a_mon.current_hp < a_mon.max_hp
            and b_mon.current_hp < b_mon.max_hp
            and idx not in obs.revealed_items
            and idx not in obs.consumed_items
        ):
            _rule_out_obs_item(obs, idx, "たべのこし")
            _rule_out_obs_item(obs, idx, "くろいヘドロ")

        if (
            idx == opp_after.active_idx
            and not a_mon.is_fainted
            and a_mon.current_hp * 2 <= a_mon.max_hp
            and my_after.active.ability != "きんちょうかん"
            and obs.consumed_items.get(idx) != "オボンのみ"
            and idx not in obs.revealed_items
        ):
            _rule_out_obs_item(obs, idx, "オボンのみ")

        if (
            idx == opp_after.active_idx
            and not a_mon.is_fainted
            and a_mon.status is not None
            and my_after.active.ability != "きんちょうかん"
            and obs.consumed_items.get(idx) != "ラムのみ"
            and idx not in obs.revealed_items
        ):
            _rule_out_obs_item(obs, idx, "ラムのみ")

        if a_mon.item == "ゴツゴツメット" and idx == opp_after.active_idx:
            if my_after.active.current_hp < my_before.active.current_hp and a_mon.current_hp < b_mon.current_hp:
                obs.revealed_items[idx] = "ゴツゴツメット"
                obs.ruled_out_items.get(idx, set()).discard("ゴツゴツメット")
        elif (
            idx == opp_after.active_idx
            and my_used_mv is not None
            and getattr(my_used_mv, "is_contact", False)
            and a_mon.current_hp < b_mon.current_hp
            and b_mon.sub_hp == 0
            and my_before.active.ability != "マジックガード"
            and idx not in obs.revealed_items
            and idx not in obs.consumed_items
        ):
            _rule_out_obs_item(obs, idx, "ゴツゴツメット")


def _pick_valid_fallback_item(
    base_id: int,
    meta_by_id: Dict[int, dict],
    excluded_items: Set[str],
    exclude_mega: bool,
    exclude_choice: bool,
    exclude_vest: bool,
) -> Optional[str]:
    meta = meta_by_id.get(base_id)
    if not meta:
        return None
    item_rates = meta.get("itemRates") or {}
    if isinstance(item_rates, dict) and item_rates:
        ordered = [k for k, _ in sorted(item_rates.items(), key=lambda kv: -float(kv[1]))]
    else:
        ordered = list(meta.get("topItems") or [])
    for cand in ordered:
        if not cand or cand in excluded_items:
            continue
        if exclude_mega and ("ナイト" in cand or "メガストーン" in cand):
            continue
        if exclude_choice and "こだわり" in cand:
            continue
        if exclude_vest and "チョッキ" in cand:
            continue
        return cand
    return None


def build_masked_opponent_team(
    db: MasterDB,
    real_opp_team: SimTeam,
    obs: SideObservation,
) -> SimTeam:
    """
    思考用の不完全情報相手チームを構築する。
    - 登場済み枠: HP割合・ランク・状態異常・観測済み技/持ち物/特性のみ実値、未判明部分は想定型で補完
    - 未登場枠: 実データの控えは見ず、選出画面6体の未登場候補から想定控えを配置
    """
    revealed_base_ids: Set[int] = {
        real_opp_team.members[i].base_id
        for i in obs.revealed_slots
        if 0 <= i < len(real_opp_team.members)
    }
    known_items_by_slot: Dict[int, str] = {}
    for i, it in obs.consumed_items.items():
        if it:
            known_items_by_slot[i] = it
    for i, it in obs.revealed_items.items():
        if it:
            known_items_by_slot[i] = it

    # 未登場枠に差し込む想定控え候補（選出画面6体のうち未登場の種族を想定優先順で抽出）
    unrevealed_pool: List[SimPokemon] = []
    seen_unrev: Set[int] = set()
    for r_idx in obs.opp_predicted_order:
        if 0 <= r_idx < len(obs.opp_belief_roster6):
            cand = obs.opp_belief_roster6[r_idx]
            if cand.base_id not in revealed_base_ids and cand.base_id not in seen_unrev:
                unrevealed_pool.append(cand)
                seen_unrev.add(cand.base_id)
    for cand in obs.opp_belief_roster6:
        if cand.base_id not in revealed_base_ids and cand.base_id not in seen_unrev:
            unrevealed_pool.append(cand)
            seen_unrev.add(cand.base_id)
    unrev_cursor = 0

    masked_members: List[SimPokemon] = []
    used_items_in_view: Set[str] = set(known_items_by_slot.values())

    for idx, real_mon in enumerate(real_opp_team.members):
        if idx in obs.revealed_slots:
            base_belief = obs.belief_by_base_id.get(real_mon.base_id)
            m = base_belief.clone() if base_belief is not None else real_mon.clone()

            # メガ進化済みなら種族マスタ・特性をメガ後へ同期
            m.base_id = real_mon.base_id
            m.has_mega_evolved = real_mon.has_mega_evolved
            if real_mon.has_mega_evolved:
                m.master = real_mon.master
                m.ability = real_mon.ability
            elif idx in obs.revealed_abilities:
                m.ability = obs.revealed_abilities[idx]

            rev_ids = obs.revealed_moves.get(idx, [])
            not_choice = idx in obs.not_choice_slots
            has_revealed_status_move = any(
                (mv_o := db.move_by_id.get(mid)) is not None and ("変化" in mv_o.category or mv_o.power <= 0)
                for mid in rev_ids
            )
            not_vest = (idx in obs.not_vest_slots) or has_revealed_status_move

            # 持ち物：判明済みなら実値（消費済ならNone）、未判明なら否定証拠・重複・メガ済を除外し次点候補へ自動繰り上げ
            if idx in obs.revealed_items:
                m.item = obs.revealed_items[idx]
            else:
                other_known = {it for s_idx, it in known_items_by_slot.items() if s_idx != idx}
                ruled_out = obs.ruled_out_items.get(idx, set())
                exclude_mega = bool(real_opp_team.used_mega and not real_mon.has_mega_evolved)
                invalid_choice = bool(not_choice and m.item and "こだわり" in m.item)
                invalid_vest = bool(not_vest and m.item and "チョッキ" in m.item)
                if (
                    not m.item
                    or m.item in other_known
                    or m.item in ruled_out
                    or (exclude_mega and ("ナイト" in m.item or "メガストーン" in m.item))
                    or invalid_choice
                    or invalid_vest
                ):
                    m.item = _pick_valid_fallback_item(
                        base_id=m.base_id,
                        meta_by_id=obs.meta_by_id,
                        excluded_items=other_known | ruled_out | used_items_in_view,
                        exclude_mega=exclude_mega,
                        exclude_choice=not_choice,
                        exclude_vest=not_vest,
                    )
                if m.item:
                    used_items_in_view.add(m.item)

            # 技：判明済みの技を最優先で入れ、残りを想定技で4枠補完
            merged_moves: List[MoveMaster] = []
            seen_mv: Set[int] = set()
            for mv_id in rev_ids:
                mv_obj = db.move_by_id.get(mv_id)
                if mv_obj is not None and mv_id not in seen_mv:
                    merged_moves.append(mv_obj)
                    seen_mv.add(mv_id)
            is_vest = bool(m.item and "チョッキ" in m.item)
            for mv_obj in m.moves:
                if len(merged_moves) >= 4:
                    break
                if mv_obj.move_id in seen_mv:
                    continue
                if is_vest and ("変化" in mv_obj.category or mv_obj.power <= 0):
                    continue
                merged_moves.append(mv_obj)
                seen_mv.add(mv_obj.move_id)
            for mv_obj in m.moves:
                if len(merged_moves) >= 4:
                    break
                if mv_obj.move_id not in seen_mv:
                    merged_moves.append(mv_obj)
                    seen_mv.add(mv_obj.move_id)
            if merged_moves:
                m.moves = merged_moves[:4]

            # 公開されている盤面状態のみコピー（HPは割合ベースで想定max_hpに換算）
            m.max_hp = calc_stat(m.master.base_hp, m.ev_hp, True, 1.0)
            if real_mon.is_fainted:
                m.current_hp = 0
            else:
                ratio = real_mon.current_hp / max(1, real_mon.max_hp)
                m.current_hp = max(1, min(m.max_hp, int(round(m.max_hp * ratio))))

            m.atk_rank = real_mon.atk_rank
            m.def_rank = real_mon.def_rank
            m.spa_rank = real_mon.spa_rank
            m.spd_rank = real_mon.spd_rank
            m.spe_rank = real_mon.spe_rank
            m.status = real_mon.status
            m.sleep_turns = real_mon.sleep_turns
            m.toxic_counter = real_mon.toxic_counter
            m.sub_hp = int(round(m.max_hp * (real_mon.sub_hp / max(1, real_mon.max_hp)))) if real_mon.sub_hp > 0 else 0
            m.protect_streak = real_mon.protect_streak
            m.protected_this_turn = real_mon.protected_this_turn
            m.flinched_this_turn = real_mon.flinched_this_turn
            m.yawn_turns = real_mon.yawn_turns
            m.taunt_turns = real_mon.taunt_turns
            m.encore_turns = real_mon.encore_turns
            m.encore_move_id = real_mon.encore_move_id
            m.last_move_id = real_mon.last_move_id if (real_mon.last_move_id in seen_mv) else None
            # こだわりロックは想定持ち物＋観測済み最終技からのみ推論（実データのlocked_move_idは覗かない）
            if m.item and "こだわり" in m.item and not not_choice and m.last_move_id is not None and m.last_move_id in seen_mv:
                m.locked_move_id = m.last_move_id
            else:
                m.locked_move_id = None
            m.disguise_broken = real_mon.disguise_broken
            m.booster_used = real_mon.booster_used
            for attr in ("_override_type", "_protean_used", "_just_switched_in", "_slow_start_turns", "_flash_fire_boost", "_charged_boost", "_bond_used"):
                if hasattr(real_mon, attr):
                    setattr(m, attr, getattr(real_mon, attr))
            stay_set = obs.moves_since_switch_in.get(idx)
            if m.item and "こだわり" in m.item and stay_set and len(stay_set) == 1:
                locked_id = obs.last_move_since_switch_in.get(idx) or next(iter(stay_set))
                m.locked_move_id = locked_id
                m.last_move_id = locked_id
            else:
                m.locked_move_id = None
            masked_members.append(m)
        else:
            # 未登場の裏枠：選出画面6体の未登場想定ポケモンから割り当て（本当の控えは一切参照しない）
            if unrev_cursor < len(unrevealed_pool):
                m = unrevealed_pool[unrev_cursor].clone()
                unrev_cursor += 1
            elif obs.opp_belief_roster6:
                m = obs.opp_belief_roster6[idx % len(obs.opp_belief_roster6)].clone()
            else:
                m = real_mon.clone()
            if m.item and (m.item in used_items_in_view or (real_opp_team.used_mega and "ナイト" in m.item)):
                m.item = None
            elif m.item:
                used_items_in_view.add(m.item)
            masked_members.append(m)

    return SimTeam(
        members=masked_members,
        active_idx=real_opp_team.active_idx,
        used_mega=real_opp_team.used_mega,
        stealth_rock=real_opp_team.stealth_rock,
        spikes=real_opp_team.spikes,
        toxic_spikes=real_opp_team.toxic_spikes,
        reflect_turns=real_opp_team.reflect_turns,
        light_screen_turns=real_opp_team.light_screen_turns,
        aurora_veil_turns=real_opp_team.aurora_veil_turns,
        tailwind_turns=real_opp_team.tailwind_turns,
    )


def _effective_preview_mult(db: MasterDB, atk_type_id: int, mon: SimPokemon) -> float:
    ab_name = mon.ability or ""
    it_name = effective_item(mon) or ""
    if atk_type_id == tid(db, "じめん") and (not is_grounded(db, mon) or ab_name == "どしょく" or it_name == "ふうせん"):
        return 0.0
    if atk_type_id == tid(db, "ほのお") and ab_name == "もらいび":
        return 0.0
    if atk_type_id == tid(db, "みず") and ab_name in ("ちょすい", "よびみず", "かんそうはだ"):
        return 0.0
    if atk_type_id == tid(db, "でんき") and ab_name in ("ちくでん", "ひらいしん", "でんきエンジン"):
        return 0.0
    t1, t2 = def_types_of(mon)
    return type_effectiveness(db, atk_type_id, t1, t2)


def select_team_from_preview(
    db: MasterDB,
    roster6: List[SimPokemon],
    opp_roster6: List[SimPokemon],
    rng: random.Random,
) -> Tuple[SimTeam, List[int]]:
    n = len(roster6)
    if n <= 3:
        members = [m.clone() for m in roster6]
        return SimTeam(members=members, active_idx=0), list(range(n))

    neutral_field = FieldState()
    m_opp = len(opp_roster6)

    matchup: List[List[float]] = [[0.0] * m_opp for _ in range(n)]
    opp_stab_types: List[List[int]] = [
        [t for t in (om.master.type1_id, om.master.type2_id) if t is not None]
        for om in opp_roster6
    ]
    is_mega_flags = [is_mega_holder(db, mon) for mon in roster6]
    lead_bonus = [score_lead_aptitude(mon) for mon in roster6]

    for i, my_mon in enumerate(roster6):
        my_spe = my_mon.eff_speed(neutral_field)
        my_atk_moves = [mv for mv in my_mon.moves if mv.power > 0 and "変化" not in mv.category]
        for j, opp_mon in enumerate(opp_roster6):
            opp_spe = opp_mon.eff_speed(neutral_field)
            opp_atk_moves = [mv for mv in opp_mon.moves if mv.power > 0 and "変化" not in mv.category]

            if my_atk_moves:
                off = max(calc_damage(db, my_mon, opp_mon, mv, neutral_field) / max(1, opp_mon.max_hp) for mv in my_atk_moves)
                off = min(1.25, off)
            else:
                off = 0.20

            if opp_atk_moves:
                dfn = max(calc_damage(db, opp_mon, my_mon, mv, neutral_field) / max(1, my_mon.max_hp) for mv in opp_atk_moves)
                dfn = min(1.25, dfn)
            else:
                dfn = 0.20

            spd_term = 0.14 if my_spe > opp_spe else (-0.14 if my_spe < opp_spe else 0.0)
            my_can_ko = off >= 0.95
            opp_can_ko = dfn >= 0.95
            if opp_can_ko and opp_spe > my_spe:
                lethal_term = -0.55
            elif opp_can_ko and opp_spe == my_spe:
                lethal_term = -0.35
            elif my_can_ko and my_spe > opp_spe:
                lethal_term = 0.45
            elif my_can_ko and not opp_can_ko and dfn < 0.50:
                lethal_term = 0.30
            elif dfn >= 0.65 and opp_spe >= my_spe and not my_can_ko:
                lethal_term = -0.22
            else:
                lethal_term = 0.0
            matchup[i][j] = off - dfn + spd_term + lethal_term

    avg_matchup = [sum(matchup[i]) / max(1, m_opp) for i in range(n)]

    candidates: List[Tuple[Tuple[int, int, int], float]] = []
    for comb in itertools.combinations(range(n), 3):
        cover_sum = 0.0
        resist_bonus = 0.0
        for j in range(m_opp):
            best_vs_j = max(matchup[idx][j] for idx in comb)
            cover_sum += best_vs_j

            for ot in opp_stab_types[j]:
                effs = [_effective_preview_mult(db, ot, roster6[idx]) for idx in comb]
                if min(effs) <= 0.5:
                    resist_bonus += 0.06
                if min(effs) >= 2.0:
                    resist_bonus -= 0.18

        cover_score = cover_sum / max(1, m_opp)
        mean_score = sum(avg_matchup[idx] for idx in comb) / 3.0

        mega_cnt = sum(1 for idx in comb if is_mega_flags[idx])
        mega_penalty = 2.6 * (mega_cnt - 1) if mega_cnt >= 2 else 0.0

        base_combo_score = cover_score * 1.35 + mean_score * 0.55 + resist_bonus - mega_penalty

        for lead_pos in range(3):
            lead_idx = comb[lead_pos]
            ordered = (lead_idx,) + tuple(idx for p, idx in enumerate(comb) if p != lead_pos)
            total_score = base_combo_score + lead_bonus[lead_idx] * 0.55 + avg_matchup[lead_idx] * 0.35
            candidates.append((ordered, total_score))

    candidates.sort(key=lambda x: x[1], reverse=True)
    top3 = candidates[:3]

    temp = 0.25
    max_s = top3[0][1]
    weights = [math.exp((s - max_s) / temp) for _, s in top3]
    chosen_order: Tuple[int, int, int] = weighted_choice(list(zip([c for c, _ in top3], weights)), rng)

    selected_members = [roster6[i].clone() for i in chosen_order]
    return SimTeam(members=selected_members, active_idx=0), list(chosen_order)


def generate_matchup_rosters(
    db: MasterDB,
    all_pool: List[PokemonMaster],
    meta_pool: List[Tuple[PokemonMaster, float]],
    meta_by_id: Dict[int, dict],
    top_teams: List[TopTeamEntry],
    rng: random.Random,
    fav_teams: Optional[List[TopTeamEntry]] = None,
    fav_rate: float = 0.10,
) -> Tuple[List[SimPokemon], List[SimPokemon], bool]:
    has_fav = bool(fav_teams) and fav_rate > 0.0
    eff_fav_rate = min(max(0.0, fav_rate), 0.60 if top_teams else 1.0) if has_fav else 0.0

    # 上位構築の比率(20%/10%/10%)は維持し、使用率ベースvs使用率ベース(60%)から eff_fav_rate(既定10%) を削って★構築枠へ割り当てる
    r = rng.random()
    is_fav_match = False
    if top_teams:
        if r < 0.20:
            p_mode, o_mode = "top", "top"           # 上位構築 vs 上位構築 (20%)
        elif r < 0.30:
            p_mode, o_mode = "top", "usage"         # 上位構築 vs 使用率ベース (10%)
        elif r < 0.40:
            p_mode, o_mode = "usage", "top"         # 使用率ベース vs 上位構築 (10%)
        elif r < 0.40 + eff_fav_rate:
            is_fav_match = True
            opp_mode = "top" if rng.random() < 0.50 else "usage"
            if rng.random() < 0.50:
                p_mode, o_mode = "fav", opp_mode
            else:
                p_mode, o_mode = opp_mode, "fav"
        else:
            p_mode, o_mode = "usage", "usage"       # 使用率ベース vs 使用率ベース (60% - fav_rate)
    else:
        if r < eff_fav_rate:
            is_fav_match = True
            if rng.random() < 0.50:
                p_mode, o_mode = "fav", "usage"
            else:
                p_mode, o_mode = "usage", "fav"
        else:
            p_mode, o_mode = "usage", "usage"

    p_entry: Optional[TopTeamEntry] = None
    if p_mode == "fav" and fav_teams:
        p_roster = [m.clone() for m in rng.choice(fav_teams).members]
    elif p_mode == "top":
        p_entry = rng.choice(top_teams)
        p_roster = [m.clone() for m in p_entry.members]
    else:
        p_roster = generate_usage_roster6(db, all_pool, meta_pool, meta_by_id, rng)

    if o_mode == "fav" and fav_teams:
        o_roster = [m.clone() for m in rng.choice(fav_teams).members]
    elif o_mode == "top":
        if p_entry is not None and len(top_teams) >= 2:
            diff_cands = [t for t in top_teams if t.team_idx != p_entry.team_idx and t.rank != p_entry.rank]
            if not diff_cands:
                diff_cands = [t for t in top_teams if t.team_idx != p_entry.team_idx]
            o_entry = rng.choice(diff_cands) if diff_cands else rng.choice(top_teams)
        else:
            o_entry = rng.choice(top_teams)
        o_roster = [m.clone() for m in o_entry.members]
    else:
        o_roster = generate_usage_roster6(db, all_pool, meta_pool, meta_by_id, rng)

    return p_roster, o_roster, is_fav_match


# =============================================================================
# 並列ワーカー実行ループ
# =============================================================================
def record_side_stats(
    stats: Dict[int, List[int]],
    detail_stats: Dict[int, dict],
    roster6: List[SimPokemon],
    picked_snapshots: List[Tuple[int, str, str]],
    won: bool,
) -> None:
    for mon in roster6:
        d = detail_stats.setdefault(mon.base_id, {"appearances": 0, "picks": 0, "leads": 0, "roles": {}, "sets": {}})
        d["appearances"] += 1

    for slot_idx, (base_id, role, set_sig) in enumerate(picked_snapshots):
        rec = stats.setdefault(base_id, [0, 0])
        rec[0] += 1
        if won:
            rec[1] += 1

        d = detail_stats.setdefault(base_id, {"appearances": 0, "picks": 0, "leads": 0, "roles": {}, "sets": {}})
        d["picks"] += 1
        is_lead = 1 if slot_idx == 0 else 0
        d["leads"] += is_lead

        r_rec = d["roles"].setdefault(role, [0, 0, 0])
        r_rec[0] += 1
        if won:
            r_rec[1] += 1
        r_rec[2] += is_lead

        s_rec = d["sets"].setdefault(set_sig, [0, 0, 0])
        s_rec[0] += 1
        if won:
            s_rec[1] += 1
        s_rec[2] += is_lead


def worker_loop(
    db_path_str: str,
    meta_path_str: str,
    top_teams_path_str: str,
    end_time: float,
    depth: int,
    max_turns: int,
    seed: int,
    closed_sheet: bool = True,
    fav_parties_path_str: str = "",
    fav_rate: float = 0.10,
) -> dict:
    db = load_master_db(Path(db_path_str))
    all_pool = [p for p in db.pokemon_by_id.values() if not p.name.startswith("メガ") and p.implemented]
    if len(all_pool) < 6:
        all_pool = [p for p in db.pokemon_by_id.values() if not p.name.startswith("メガ")]

    meta_pool, meta_by_id = load_meta_priors(Path(meta_path_str), db)
    top_teams = load_top_teams(Path(top_teams_path_str), db)
    fav_teams = load_favorite_parties(Path(fav_parties_path_str), db) if fav_parties_path_str else []

    rng = random.Random(seed)
    games = 0
    fav_games = 0
    turns_sum = 0
    stats: Dict[int, List[int]] = {}
    detail_stats: Dict[int, dict] = {}

    while time.time() < end_time:
        p_roster6, o_roster6, is_fav_match = generate_matchup_rosters(db, all_pool, meta_pool, meta_by_id, top_teams, rng, fav_teams=fav_teams, fav_rate=fav_rate)

        if closed_sheet:
            p_belief_of_o6 = build_belief_roster(db, o_roster6, meta_by_id, rng)
            o_belief_of_p6 = build_belief_roster(db, p_roster6, meta_by_id, rng)
            pt, _ = select_team_from_preview(db, p_roster6, p_belief_of_o6, rng)
            ot, _ = select_team_from_preview(db, o_roster6, o_belief_of_p6, rng)
            _, pred_o_order = select_team_from_preview(db, p_belief_of_o6, p_roster6, rng)
            _, pred_p_order = select_team_from_preview(db, o_belief_of_p6, o_roster6, rng)
            p_obs = SideObservation(opp_belief_roster6=p_belief_of_o6, opp_predicted_order=pred_o_order, meta_by_id=meta_by_id)
            o_obs = SideObservation(opp_belief_roster6=o_belief_of_p6, opp_predicted_order=pred_p_order, meta_by_id=meta_by_id)
        else:
            pt, _ = select_team_from_preview(db, p_roster6, o_roster6, rng)
            ot, _ = select_team_from_preview(db, o_roster6, p_roster6, rng)
            p_obs = None
            o_obs = None

        p_snapshots = [(m.base_id, classify_role(m), make_set_signature(m, classify_role(m))) for m in pt.members]
        o_snapshots = [(m.base_id, classify_role(m), make_set_signature(m, classify_role(m))) for m in ot.members]

        field = FieldState()
        on_switch_in(db, pt, ot, field)
        on_switch_in(db, ot, pt, field)
        if closed_sheet and p_obs is not None and o_obs is not None:
            observe_active_entry(p_obs, ot)
            observe_active_entry(o_obs, pt)

        turn = 0
        while not pt.is_defeated and not ot.is_defeated and turn < max_turns and time.time() < end_time:
            if closed_sheet and p_obs is not None and o_obs is not None:
                ot_view_for_p = build_masked_opponent_team(db, ot, p_obs)
                pt_view_for_o = build_masked_opponent_team(db, pt, o_obs)
                pa = choose_best_action(db, pt, ot_view_for_p, field, depth)
                oa = choose_best_action(db, ot, pt_view_for_o, field, depth)
                pt_before, ot_before = pt, ot
                pt, ot, field = step_turn(db, pt, ot, field, pa, oa, rng=rng)
                observe_after_turn(p_obs, ot_before, ot, oa, pt_before, pt, my_action=pa, field=field, db=db)
                observe_after_turn(o_obs, pt_before, pt, pa, ot_before, ot, my_action=oa, field=field, db=db)
            else:
                pa = choose_best_action(db, pt, ot, field, depth)
                oa = choose_best_action(db, ot, pt, field, depth)
                pt, ot, field = step_turn(db, pt, ot, field, pa, oa, rng=rng)
            turn += 1

        if not pt.is_defeated and not ot.is_defeated and turn < max_turns:
            # ?????????????????????????????
            break

        games += 1
        if is_fav_match:
            fav_games += 1
        turns_sum += max(1, turn)
        p_win = ot.is_defeated and not pt.is_defeated
        o_win = pt.is_defeated and not ot.is_defeated

        record_side_stats(stats, detail_stats, p_roster6, p_snapshots, p_win)
        record_side_stats(stats, detail_stats, o_roster6, o_snapshots, o_win)

    return {"games": games, "fav_games": fav_games, "turns_sum": turns_sum, "stats": stats, "detail_stats": detail_stats}


# =============================================================================
# 履歴管理（上限5万試合スライディングウィンドウ＋1000試合ごと0.95倍指数減衰）
# =============================================================================
def bootstrap_history_if_needed(history_dir: Path, out_path: Path, max_games: int) -> None:
    history_dir.mkdir(parents=True, exist_ok=True)
    if list(history_dir.glob("batch_*.json")) or not out_path.exists():
        return

    try:
        data = json.loads(out_path.read_text(encoding="utf-8"))
        orig_games = int(data.get("total_games", 0))
        if orig_games <= 0:
            return
        avg_turns = float(data.get("avg_turns", 10.0))
        scale = min(1.0, max_games / float(orig_games)) if max_games > 0 else 1.0
        scaled_games = max(1, int(round(orig_games * scale)))
        scaled_turns = max(1, int(round(scaled_games * avg_turns)))

        stats: Dict[str, List[int]] = {}
        for item in data.get("pokemon_stats", []):
            pid = str(int(item["pokemon_id"]))
            g = max(0, int(round(int(item.get("games", 0)) * scale)))
            w = max(0, min(g, int(round(int(item.get("wins", 0)) * scale))))
            if g > 0:
                stats[pid] = [g, w]

        legacy_file = history_dir / "batch_00000000_000000_000_legacy.json"
        legacy_payload = {
            "created_at": data.get("updated_at", datetime.now(timezone.utc).isoformat()),
            "games": scaled_games,
            "turns_sum": scaled_turns,
            "stats": stats,
        }
        legacy_file.write_text(json.dumps(legacy_payload, ensure_ascii=False), encoding="utf-8")
        print(f"[履歴移行] 既存 {orig_games}試合 -> {scaled_games}試合 に圧縮して初期履歴を作成しました")
    except Exception as e:
        print(f"[警告] 既存データの履歴移行をスキップしました: {e}")


def merge_detail_chunk(dst: Dict[int, dict], src: Dict[int, dict]) -> None:
    for pid, d in src.items():
        tgt = dst.setdefault(pid, {"appearances": 0, "picks": 0, "leads": 0, "roles": {}, "sets": {}})
        tgt["appearances"] += int(d.get("appearances", 0))
        tgt["picks"] += int(d.get("picks", 0))
        tgt["leads"] += int(d.get("leads", 0))
        for role, triple in d.get("roles", {}).items():
            r_rec = tgt["roles"].setdefault(role, [0, 0, 0])
            r_rec[0] += int(triple[0])
            r_rec[1] += int(triple[1])
            r_rec[2] += int(triple[2])
        for sig, triple in d.get("sets", {}).items():
            s_rec = tgt["sets"].setdefault(sig, [0, 0, 0])
            s_rec[0] += int(triple[0])
            s_rec[1] += int(triple[1])
            s_rec[2] += int(triple[2])


def save_chunk_history(
    history_dir: Path,
    games: int,
    turns_sum: int,
    stats: Dict[int, List[int]],
    detail_stats: Dict[int, dict],
) -> None:
    if games <= 0:
        return
    history_dir.mkdir(parents=True, exist_ok=True)
    now = datetime.now(timezone.utc)
    stamp = now.strftime("%Y%m%d_%H%M%S_") + f"{now.microsecond // 1000:03d}"
    batch_file = history_dir / f"batch_{stamp}.json"
    payload = {
        "created_at": now.isoformat(),
        "schema_version": 2,
        "games": games,
        "turns_sum": turns_sum,
        "stats": {str(pid): [g, w] for pid, (g, w) in stats.items()},
        "detail_stats": {str(pid): d for pid, d in detail_stats.items()},
    }
    batch_file.write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")


def prune_and_merge_history(
    history_dir: Path,
    max_games: int,
    decay_rate: float = 0.95,
    decay_step: float = 1000.0,
) -> Tuple[int, float, float, Dict[int, List[float]], Dict[int, dict], int]:
    files = sorted(history_dir.glob("batch_*.json"), key=lambda p: p.name, reverse=True)
    total_games = 0
    effective_games = 0.0
    weighted_turns = 0.0
    merged: Dict[int, List[float]] = {}
    merged_detail: Dict[int, dict] = {}
    deleted_count = 0
    use_decay = (0.0 < decay_rate < 1.0) and (decay_step > 0.0)

    for fpath in files:
        if max_games > 0 and total_games >= max_games:
            try:
                fpath.unlink()
                deleted_count += 1
            except OSError:
                pass
            continue

        try:
            data = json.loads(fpath.read_text(encoding="utf-8"))
            g_file = int(data.get("games", 0))
            t_file = int(data.get("turns_sum", 0))
            stats_file = data.get("stats", {})
            detail_file = data.get("detail_stats", {})
        except Exception:
            continue

        if g_file <= 0:
            continue

        remaining = (max_games - total_games) if max_games > 0 else g_file
        if max_games > 0 and g_file > remaining:
            ratio = remaining / float(g_file)
            g_used = remaining
            t_used = t_file * ratio
        else:
            ratio = 1.0
            g_used = g_file
            t_used = float(t_file)

        age_games = total_games + (g_used * 0.5)
        weight = (decay_rate ** (age_games / decay_step)) if use_decay else 1.0

        total_games += g_used
        effective_games += g_used * weight
        weighted_turns += t_used * weight

        scale = ratio * weight
        for pid_str, pair in stats_file.items():
            pid = int(pid_str)
            g_add = float(pair[0]) * scale
            w_add = float(pair[1]) * scale
            if g_add > 0.0:
                rec = merged.setdefault(pid, [0.0, 0.0])
                rec[0] += g_add
                rec[1] += w_add

        for pid_str, d in detail_file.items():
            pid = int(pid_str)
            tgt = merged_detail.setdefault(pid, {"appearances": 0.0, "picks": 0.0, "leads": 0.0, "roles": {}, "sets": {}})
            tgt["appearances"] += float(d.get("appearances", 0.0)) * scale
            tgt["picks"] += float(d.get("picks", 0.0)) * scale
            tgt["leads"] += float(d.get("leads", 0.0)) * scale
            for role, triple in d.get("roles", {}).items():
                r_rec = tgt["roles"].setdefault(role, [0.0, 0.0, 0.0])
                r_rec[0] += float(triple[0]) * scale
                r_rec[1] += float(triple[1]) * scale
                r_rec[2] += float(triple[2]) * scale
            for sig, triple in d.get("sets", {}).items():
                s_rec = tgt["sets"].setdefault(sig, [0.0, 0.0, 0.0])
                s_rec[0] += float(triple[0]) * scale
                s_rec[1] += float(triple[1]) * scale
                s_rec[2] += float(triple[2]) * scale

    return total_games, effective_games, weighted_turns, merged, merged_detail, deleted_count


def save_json(
    out_path: Path,
    db: MasterDB,
    total_games: int,
    effective_games: float,
    weighted_turns: float,
    depth: int,
    merged: Dict[int, List[float]],
    merged_detail: Dict[int, dict],
    assets_out_path: Optional[Path] = None,
) -> None:
    items = []
    for pid, (wg, ww) in sorted(merged.items(), key=lambda kv: kv[1][0], reverse=True):
        if wg <= 0.0:
            continue
        name = db.pokemon_by_id[pid].name if pid in db.pokemon_by_id else str(pid)
        eff_g = max(1, int(round(wg)))
        eff_w = max(0, min(eff_g, int(round(ww))))
        win_rate = round(max(0.0, min(1.0, ww / wg)), 4)

        entry: dict = {
            "pokemon_id": pid,
            "name": name,
            "games": eff_g,
            "wins": eff_w,
            "win_rate": win_rate,
        }

        d = merged_detail.get(pid)
        if d and d.get("picks", 0.0) > 0.0:
            apps = d["appearances"]
            picks = d["picks"]
            leads = d["leads"]
            entry["party_appearances"] = max(1, int(round(apps)))
            entry["pick_rate"] = round(min(1.0, picks / max(1e-6, apps)), 4) if apps > 0.0 else 0.0
            entry["lead_rate"] = round(min(1.0, leads / max(1e-6, picks)), 4)

            role_stats = {}
            for role, (rg, rw, rl) in sorted(d["roles"].items(), key=lambda kv: kv[1][0], reverse=True):
                if rg <= 0.0:
                    continue
                role_stats[role] = {
                    "games": max(1, int(round(rg))),
                    "win_rate": round(max(0.0, min(1.0, rw / rg)), 4),
                    "lead_rate": round(max(0.0, min(1.0, rl / rg)), 4),
                }
            if role_stats:
                entry["role_stats"] = role_stats

            top_sets = []
            sorted_sets = sorted(
                d["sets"].items(),
                key=lambda kv: (kv[1][0], (kv[1][1] / max(1e-6, kv[1][0]))),
                reverse=True,
            )[:4]
            for sig, (sg, sw, sl) in sorted_sets:
                if sg <= 0.0:
                    continue
                parts = sig.split("|")
                s_role = parts[0] if len(parts) > 0 else "attacker"
                s_item = parts[1] if len(parts) > 1 else "なし"
                s_moves = parts[2].split(",") if len(parts) > 2 and parts[2] else []
                top_sets.append({
                    "role": s_role,
                    "item": None if s_item == "なし" else s_item,
                    "moves": s_moves,
                    "games": max(1, int(round(sg))),
                    "win_rate": round(max(0.0, min(1.0, sw / sg)), 4),
                    "lead_rate": round(max(0.0, min(1.0, sl / sg)), 4),
                })
            if top_sets:
                entry["top_sets"] = top_sets

        items.append(entry)

    payload = {
        "updated_at": datetime.now(timezone.utc).isoformat(),
        "format": "6v6_preview_pick3",
        "total_games": total_games,
        "effective_games": round(effective_games, 1),
        "search_depth": depth,
        "avg_turns": round(weighted_turns / max(1e-6, effective_games), 2),
        "pokemon_stats": items,
    }
    json_text = json.dumps(payload, ensure_ascii=False, indent=2)
    out_path.write_text(json_text, encoding="utf-8")

    if assets_out_path is not None and assets_out_path.resolve() != out_path.resolve():
        assets_out_path.parent.mkdir(parents=True, exist_ok=True)
        assets_out_path.write_text(json_text, encoding="utf-8")


# =============================================================================
# Git 自動コミット・rebase・push 処理（self_play_priors / assets / meta_priors 競合自動解決）
# =============================================================================
def git_auto_push(
    out_path: Path,
    commit_msg: str,
    meta_path: Optional[Path] = None,
    assets_out_path: Optional[Path] = None,
) -> None:
    print("=== GitHubへ自動push中 ===")
    latest_content = out_path.read_text(encoding="utf-8")
    out_resolved = out_path.resolve()
    assets_resolved = (
        assets_out_path.resolve()
        if (assets_out_path is not None and assets_out_path.resolve() != out_resolved)
        else None
    )
    meta_resolved = (
        meta_path.resolve()
        if meta_path is not None
        else Path("app/src/main/assets/meta_priors.json").resolve()
    )

    add_targets = [str(out_path)]
    if assets_out_path is not None and assets_resolved is not None and assets_out_path.exists():
        add_targets.append(str(assets_out_path))

    subprocess.run(["git", "add", *add_targets], check=True)
    diff_cached = subprocess.run(["git", "diff", "--cached", "--quiet"])
    if diff_cached.returncode != 0:
        subprocess.run(["git", "commit", "-m", commit_msg], check=True)

    pull_res = subprocess.run(["git", "pull", "--rebase", "--autostash"])
    if pull_res.returncode != 0:
        allowed_resolved = {p for p in (out_resolved, assets_resolved, meta_resolved) if p is not None}
        for _ in range(20):
            unmerged_res = subprocess.run(
                ["git", "diff", "--name-only", "--diff-filter=U"],
                capture_output=True,
                text=True,
            )
            unmerged = [line.strip() for line in unmerged_res.stdout.splitlines() if line.strip()]
            if not unmerged:
                break

            unresolved_others = [u for u in unmerged if Path(u).resolve() not in allowed_resolved]
            if unresolved_others:
                print(f"[エラー] 自動解決対象外のファイルで競合が発生しました: {unresolved_others}")
                print("手動で競合を解決してから git push を実行してください。")
                sys.exit(1)

            for u in unmerged:
                u_path = Path(u)
                u_resolved = u_path.resolve()
                if u_resolved == out_resolved or (assets_resolved is not None and u_resolved == assets_resolved):
                    print(f"[自動解決] {u} の競合を今回の最新結果で上書きします")
                    u_path.write_text(latest_content, encoding="utf-8")
                    subprocess.run(["git", "add", "--", u], check=True)
                elif u_resolved == meta_resolved:
                    print(f"[自動解決] {u_path.name} の競合をリモート最新(--ours)で解決します")
                    subprocess.run(["git", "checkout", "--ours", "--", u], check=True)
                    subprocess.run(["git", "add", "--", u], check=True)

            staged_empty = subprocess.run(["git", "diff", "--cached", "--quiet"]).returncode == 0
            if staged_empty:
                print("[自動解決] 変更差分がなくなったため該当コミットを skip して rebase を続行します")
                cont_res = subprocess.run(["git", "rebase", "--skip"])
            else:
                cont_res = subprocess.run(["git", "-c", "core.editor=true", "rebase", "--continue"])

            if cont_res.returncode == 0:
                break
        else:
            print("[エラー] rebase の自動解決が上限回数に達しました。git status を確認してください。")
            sys.exit(1)

    subprocess.run(["git", "push"], check=True)
    print("=== GitHubへのpushが完了しました ===")


def main() -> None:
    parser = argparse.ArgumentParser(description="Pokemon Champions 自己対戦シミュレーター（6体見せ合い・3体選出・全特性対応）")
    parser.add_argument("--minutes", type=float, default=10.0, help="実行時間（分）")
    parser.add_argument("--hours", type=float, default=0.0, help="実行時間（時間、指定時は --minutes より優先）")
    parser.add_argument("--depth", type=int, default=4, choices=[1, 2, 3, 4, 5], help="基本探索深度 (1〜5、終盤は自動で+1・上限5)")
    parser.add_argument("--workers", type=int, default=max(1, (os.cpu_count() or 2) - 1), help="並列プロセス数")
    parser.add_argument("--max-turns", type=int, default=60, help="1試合の最大ターン数")
    parser.add_argument("--max-games", type=int, default=50000, help="保持する最大累計試合数（超過した古い履歴は自動削除）")
    parser.add_argument("--decay-rate", type=float, default=0.95, help="指数減衰率（decay-step試合ごとに掛ける比率。1.0で無効）")
    parser.add_argument("--decay-step", type=float, default=1000.0, help="指数減衰の基準試合数")
    parser.add_argument("--history-dir", type=str, default="self_play_history", help="履歴バッチの保存フォルダ")
    parser.add_argument("--db", type=str, default="app/src/main/assets/databases/pokemon_master.db", help="DBパス")
    parser.add_argument("--meta", type=str, default="app/src/main/assets/meta_priors.json", help="使用率JSONパス")
    parser.add_argument("--top-teams", type=str, default="top_teams.json", help="上位構築JSONパス")
    parser.add_argument("--fav-parties", type=str, default="favorite_parties.json", help="アプリお気に入り★構築JSONパス")
    parser.add_argument("--fav-rate", type=float, default=0.10, help="使用率vs使用率から削って★構築を混ぜる割合 (既定: 0.10)")
    parser.add_argument("--no-adb-pull", action="store_true", help="起動時のadbによるfavorite_parties.json自動同期を無効化")
    parser.add_argument("--out", type=str, default="self_play_priors.json", help="出力JSONパス")
    parser.add_argument(
        "--assets-out",
        type=str,
        default="app/src/main/assets/self_play_priors.json",
        help="Androidアセット側の同期先JSONパス（空文字で無効）",
    )
    parser.add_argument("--open-sheet", action="store_true", help="型公開（オープンシート）モードで実行する（未指定時は実戦準拠の型非公開）")
    parser.add_argument("--push", action="store_true", help="終了後に自動rebaseの上でGitHubへpushする")
    args = parser.parse_args()

    total_minutes = args.hours * 60.0 if args.hours > 0 else args.minutes
    db_path = Path(args.db)
    if not db_path.exists():
        print(f"[エラー] DBが見つかりません: {db_path.resolve()}")
        sys.exit(1)

    db = load_master_db(db_path)
    out_path = Path(args.out)
    assets_out_path = Path(args.assets_out) if args.assets_out.strip() else None
    history_dir = Path(args.history_dir)
    meta_path = Path(args.meta)
    top_teams_path = Path(args.top_teams)

    fav_parties_path = Path(args.fav_parties) if args.fav_parties.strip() else Path("favorite_parties.json")
    if not args.no_adb_pull and args.fav_rate > 0.0:
        pull_favorite_parties_from_adb(fav_parties_path)

    meta_pool, _ = load_meta_priors(meta_path, db)
    top_teams = load_top_teams(top_teams_path, db)
    fav_teams = load_favorite_parties(fav_parties_path, db) if args.fav_rate > 0.0 else []
    eff_fav_pct = int(round(min(max(0.0, args.fav_rate), 0.60 if top_teams else 1.0) * 100)) if fav_teams else 0

    bootstrap_history_if_needed(history_dir, out_path, args.max_games)

    if top_teams:
        usage_pct = max(0, 60 - eff_fav_pct)
        fav_part = f" / ★構築({len(fav_teams)}PT)vsランダム:{eff_fav_pct}%" if eff_fav_pct > 0 else ""
        mode_desc = (
            f"上位vs上位({len(top_teams)}PT・欠陥/同順位除外):20% / 上位vs使用率:20%"
            f"{fav_part} / 使用率vs使用率({len(meta_pool)}体):{usage_pct}%"
        )
    else:
        usage_pct = max(0, 100 - eff_fav_pct)
        fav_part = f"★構築({len(fav_teams)}PT)vs使用率:{eff_fav_pct}% / " if eff_fav_pct > 0 else ""
        mode_desc = f"上位構築なし -> {fav_part}制約付き使用率生成({len(meta_pool)}体):{usage_pct}%"
    closed_sheet = not args.open_sheet
    sheet_desc = "クローズドシート(型非公開)" if closed_sheet else "オープンシート(型公開)"
    decay_desc = f"減衰={args.decay_rate:g}/{int(args.decay_step)}試合" if 0.0 < args.decay_rate < 1.0 else "減衰なし"
    print(
        f"=== 自己対戦開始(6v6見せ合い→3体選出・{sheet_desc}): {total_minutes:.1f}分間 / depth={args.depth}(終盤+1) "
        f"/ workers={args.workers} / 上限={args.max_games}試合 / {decay_desc} / {mode_desc} ==="
    )
    set_prevent_sleep(True)
    start_t = time.time()
    end_t = start_t + total_minutes * 60.0

    session_games = 0
    session_fav_games = 0
    total_games = 0
    effective_games = 0.0
    weighted_turns = 0.0
    merged: Dict[int, List[float]] = {}
    merged_detail: Dict[int, dict] = {}

    try:
        chunk_sec = 300.0
        while time.time() < end_t:
            chunk_end = min(end_t, time.time() + chunk_sec)
            chunk_games = 0
            chunk_turns = 0
            chunk_stats: Dict[int, List[int]] = {}
            chunk_detail: Dict[int, dict] = {}

            with ProcessPoolExecutor(max_workers=args.workers) as ex:
                futs = [
                    ex.submit(
                        worker_loop,
                        str(db_path),
                        str(meta_path),
                        str(top_teams_path),
                        chunk_end,
                        args.depth,
                        args.max_turns,
                        int(time.time() * 1000) + i * 997,
                        closed_sheet,
                        str(fav_parties_path) if fav_teams else "",
                        args.fav_rate,
                    )
                    for i in range(args.workers)
                ]
                for f in as_completed(futs):
                    res = f.result()
                    chunk_games += res["games"]
                    session_fav_games += res.get("fav_games", 0)
                    chunk_turns += res["turns_sum"]
                    for pid, (g, w) in res["stats"].items():
                        rec = chunk_stats.setdefault(pid, [0, 0])
                        rec[0] += g
                        rec[1] += w
                    merge_detail_chunk(chunk_detail, res["detail_stats"])

            session_games += chunk_games
            save_chunk_history(history_dir, chunk_games, chunk_turns, chunk_stats, chunk_detail)
            total_games, effective_games, weighted_turns, merged, merged_detail, deleted = prune_and_merge_history(
                history_dir,
                args.max_games,
                decay_rate=args.decay_rate,
                decay_step=args.decay_step,
            )
            save_json(
                out_path, db, total_games, effective_games, weighted_turns,
                args.depth, merged, merged_detail, assets_out_path=assets_out_path,
            )

            elapsed = time.time() - start_t
            del_note = f" / 古い履歴{deleted}件削除" if deleted > 0 else ""
            avg_t = weighted_turns / max(1e-6, effective_games)
            print(
                f"[進捗] 今回+{session_games}試合(うち★{session_fav_games}) (累計保持={total_games}/{args.max_games}試合 / "
                f"実効={effective_games:.0f}試合{del_note}) "
                f"/ 経過={elapsed/60:.1f}分 / 平均{avg_t:.1f}T "
                f"/ {session_games/max(0.1, elapsed):.2f}試合/秒"
            )
    finally:
        set_prevent_sleep(False)

    total_games, effective_games, weighted_turns, merged, merged_detail, _ = prune_and_merge_history(
        history_dir,
        args.max_games,
        decay_rate=args.decay_rate,
        decay_step=args.decay_step,
    )
    save_json(
        out_path, db, total_games, effective_games, weighted_turns,
        args.depth, merged, merged_detail, assets_out_path=assets_out_path,
    )
    elapsed = max(0.1, time.time() - start_t)
    print(
        f"=== 完了: 今回+{session_games}試合 / 累計保持={total_games}試合 (実効={effective_games:.0f}試合) "
        f"/ 経過={elapsed/60:.1f}分 / 出力={out_path.resolve()} ==="
    )

    if args.push and out_path.exists():
        msg = f"Update self_play_priors.json ({total_games} games, eff={effective_games:.0f}, depth={args.depth}, 6v6)"
        git_auto_push(out_path, msg, meta_path=meta_path, assets_out_path=assets_out_path)


if __name__ == "__main__":
    main()