"""
Pokemon Champions 特性・タイプ固有能力モジュール (self_play.py 用)
シングルバトル(3v3)で機能する全特性をイベントフック単位で実装する。
"""

from __future__ import annotations
import random
from typing import Dict, Optional, Set, Tuple

# =============================================================================
# 技カテゴリ・特性分類セット
# =============================================================================
POWDER_MOVES: Set[str] = {
    "しびれごな", "ねむりごな", "どくのこな", "キノコのほうし", "わたほうし", "いかりのこな",
}
BITE_MOVES: Set[str] = {
    "かみつく", "かみくだく", "ほのおのキバ", "こおりのキバ", "かみなりのキバ",
    "どくどくのキバ", "サイコファング", "エラがみ", "くらいつく", "ひっさつまえば",
}
PUNCH_MOVES: Set[str] = {
    "ほのおのパンチ", "れいとうパンチ", "かみなりパンチ", "マッハパンチ", "バレットパンチ",
    "ドレインパンチ", "スカイアッパー", "アームハンマー", "きあいパンチ", "グロウパンチ",
    "コメットパンチ", "シャドーパンチ", "メガトンパンチ", "れんぞくパンチ", "あんこくきょうだ",
    "ふんどのこぶし", "ぶちかまし", "ジェットパンチ", "アイスハンマー",
}
PULSE_MOVES: Set[str] = {
    "みずのはどう", "あくのはどう", "りゅうのはどう", "はどうだん", "だいちのはどう", "いやしのはどう",
}
SLICE_MOVES: Set[str] = {
    "つじぎり", "リーフブレード", "せいなるつるぎ", "サイコカッター", "シェルブレード",
    "エアスラッシュ", "エアカッター", "シザークロス", "アクアカッター", "ひけん・ちえなみ",
    "がんせきアックス", "むねんのつるぎ", "ネズミざん", "ソーラーブレード", "れんぞくぎり",
    "いあいぎり", "きりさく", "つばめがえし", "クロスポイズン",
}
RECOIL_MOVES: Set[str] = {
    "すてみタックル", "ブレイブバード", "フレアドライブ", "もろはのずつき", "ウッドハンマー",
    "ワイルドボルト", "ウェーブタスク", "ボルテッカー", "とっしん", "じごくぐるま",
    "アフロブレイク", "とびひざげり", "とびげり", "かかとおとし",
}
BULLET_MOVES: Set[str] = {
    "シャドーボール", "エナジーボール", "きあいだま", "ヘドロばくだん", "タネばくだん",
    "ロックブラスト", "タネマシンガン", "ウェザーボール", "エレキボール", "ジャイロボール",
    "はどうだん", "アシッドボム", "かえんだん", "マグネットボム", "どろばくだん", "ミストボール",
}
SOUND_MOVES: Set[str] = {
    "ハイパーボイス", "ばくおんぱ", "むしのさざめき", "フレアソング", "うたかたのアリア",
    "アンコール", "ほえる", "オーバードライブ", "チャームボイス", "バークアウト", "りんしょう",
}
DRAIN_MOVES: Set[str] = {
    "ギガドレイン", "ドレインパンチ", "ドレインキッス", "きゅうけつ", "メガドレイン",
    "すいとる", "パラボラチャージ", "ウッドホーン", "デスウイング", "ちからをすいとる",
}
EXPLOSION_MOVES: Set[str] = {"じばく", "だいばくはつ", "ミストバースト"}
MULTI_HIT_MOVES: Set[str] = {
    "つららばり", "ロックブラスト", "タネマシンガン", "ミサイルばり", "ボーンラッシュ",
    "みずしゅりけん", "スケイルショット", "トリプルアクセル", "ネズミざん", "すいりゅうれんだ",
}
NON_CONTACT_PHYSICAL: Set[str] = {
    "じしん", "いわなだれ", "ストーンエッジ", "ロックブラスト", "がんせきふうじ",
    "ステルスロック", "タネばくだん", "タネマシンガン", "つららばり", "つららおとし",
    "じならし", "マグニチュード", "ダストシュート", "せいなるほのお", "サイコカッター",
    "リーフブレード", "ドラゴンテール", "はっぱカッター", "みずしゅりけん",
}

MOLD_BREAKER_ABILITIES: Set[str] = {"かたやぶり", "ターボブレイズ", "テラボルテージ"}
IGNORE_BY_MOLD_BREAKER: Set[str] = {
    "あついしぼう", "ふゆう", "うなぎのぼり", "もらいび", "ちょすい", "よびみず", "かんそうはだ",
    "ちくでん", "ひらいしん", "でんきエンジン", "そうしょく", "どしょく", "マルチスケイル",
    "ハードロック", "フィルター", "がんじょう", "てんねん", "ばけのかわ", "ファーコート",
    "もふもふ", "はどうのぼうご", "たいねつ", "すいほう", "きよめのしお", "ぼうおん",
    "ぼうだん", "ぼうじん", "クリアボディ", "しろいけむり", "ミラーアーマー", "マジックミラー",
    "じょおうのいげん", "テイルアーマー", "ふみん", "やるき", "スイートベール", "じゅうなん",
    "めんえき", "みずのベール", "どんかん", "マイペース", "せいしんりょく", "アロマベール",
    "シェルアーマー", "カブトアーマー", "ふしぎなうろこ", "くさのけがわ",
}

SKIN_ABILITIES: Dict[str, str] = {
    "スカイスキン": "ひこう",
    "フェアリースキン": "フェアリー",
    "フリーズスキン": "こおり",
    "ドラゴンスキン": "ドラゴン",
}

PINCH_ABILITIES: Dict[str, str] = {
    "げきりゅう": "みず",
    "しんりょく": "くさ",
    "もうか": "ほのお",
    "むしのしらせ": "むし",
}

WEATHER_NEGATE_ABILITIES: Set[str] = {"ノーてんき", "エアロック"}


# =============================================================================
# 共通ヘルパー
# =============================================================================
def _tid(db, name: str) -> int:
    return db.type_id_by_name.get(name, -1)


def _has_type(mon, type_id: int) -> bool:
    return type_id >= 0 and (mon.master.type1_id == type_id or mon.master.type2_id == type_id)


def _is_mold_broken(atk, dfn_ability: str) -> bool:
    return atk is not None and atk.ability in MOLD_BREAKER_ABILITIES and dfn_ability in IGNORE_BY_MOLD_BREAKER


def _eff_dfn_ability(atk, dfn) -> str:
    if _is_mold_broken(atk, dfn.ability):
        return ""
    return dfn.ability


def is_contact_move(atk, move) -> bool:
    if atk.ability == "えんかく":
        return False
    if "物理" not in move.category or move.power <= 0:
        return False
    return move.name not in NON_CONTACT_PHYSICAL


def effective_weather(pt, ot, field) -> Optional[str]:
    if pt.active.ability in WEATHER_NEGATE_ABILITIES or ot.active.ability in WEATHER_NEGATE_ABILITIES:
        return None
    return field.weather


def is_grounded_ext(db, mon) -> bool:
    if _has_type(mon, _tid(db, "ひこう")):
        return False
    if mon.ability in ("ふゆう", "うなぎのぼり"):
        return False
    if mon.item and "ふうせん" in mon.item and mon.ability != "ぶきよう":
        return False
    return True


def can_switch_out(db, team, opp_team) -> bool:
    p = team.active
    opp = opp_team.active
    if p.is_fainted or opp.is_fainted:
        return True
    if p.ability == "にげあし":
        return True
    if opp.ability == "かげふみ" and not _has_type(p, _tid(db, "ゴースト")) and p.ability != "かげふみ":
        return False
    return True


def get_effective_priority(db, atk, move) -> int:
    prio = move.priority
    is_status = ("変化" in move.category or move.power <= 0)
    if atk.ability == "いたずらごころ" and is_status:
        prio += 1
    elif atk.ability == "はやてのつばさ" and atk.current_hp == atk.max_hp and move.type_id == _tid(db, "ひこう"):
        prio += 1
    return prio


def get_effective_accuracy(db, atk, dfn, move, field) -> float:
    if atk.ability == "ノーガード" or dfn.ability == "ノーガード":
        return 1.0
    if move.name == "どくどく" and _has_type(atk, _tid(db, "どく")):
        return 1.0

    acc = max(1, min(100, move.accuracy)) / 100.0
    if atk.ability == "ふくがん":
        acc = min(1.0, acc * 1.3)
    if atk.ability == "はりきり" and "物理" in move.category and move.power > 0:
        acc *= 0.8

    if atk.ability not in ("するどいめ", "はっこう"):
        if dfn.ability == "すながくれ" and field.weather == "sand":
            acc *= 0.8
        elif dfn.ability == "ゆきがくれ" and field.weather == "snow":
            acc *= 0.8
    return max(0.05, min(1.0, acc))


# =============================================================================
# 状態異常・能力変化フック
# =============================================================================
def can_apply_status_ext(
    db,
    atk,
    dfn,
    status: str,
    field,
    move_name: str = "",
) -> bool:
    if dfn.status is not None or dfn.sub_hp > 0:
        return False

    dfn_ab = _eff_dfn_ability(atk, dfn)
    if dfn_ab == "きよめのしお":
        return False
    if dfn_ab == "リーフガード" and field.weather == "sun":
        return False
    if field.terrain == "misty" and is_grounded_ext(db, dfn):
        return False

    # くさタイプ・ぼうじんは粉技無効
    if move_name in POWDER_MOVES:
        if _has_type(dfn, _tid(db, "くさ")) or dfn_ab == "ぼうじん":
            return False

    if status == "やけど":
        if _has_type(dfn, _tid(db, "ほのお")):
            return False
        if dfn_ab in ("みずのベール", "すいほう", "ねつこうかん"):
            return False
    elif status == "まひ":
        if _has_type(dfn, _tid(db, "でんき")):
            return False
        # タイプ固有能力: じめんタイプはでんじは無効
        if move_name == "でんじは" and _has_type(dfn, _tid(db, "じめん")):
            return False
        if dfn_ab == "じゅうなん":
            return False
    elif status in ("どく", "もうどく"):
        if atk is None or atk.ability != "ふしょく":
            if _has_type(dfn, _tid(db, "どく")) or _has_type(dfn, _tid(db, "はがね")):
                return False
        if dfn_ab == "めんえき":
            return False
    elif status == "ねむり":
        if field.terrain == "electric" and is_grounded_ext(db, dfn):
            return False
        if dfn_ab in ("ふみん", "やるき", "スイートベール"):
            return False

    return True


def apply_stat_change(
    target,
    stat: str,
    delta: int,
    source=None,
    is_opponent_effect: bool = False,
) -> int:
    """能力変化を適用し、あまのじゃく・クリアボディ・まけんき・かちき・ミラーアーマー等を処理する"""
    if delta == 0:
        return 0

    eff_delta = -delta if target.ability == "あまのじゃく" else delta
    tgt_ab = _eff_dfn_ability(source, target) if is_opponent_effect else target.ability

    if is_opponent_effect and eff_delta < 0:
        if tgt_ab in ("クリアボディ", "しろいけむり"):
            return 0
        if tgt_ab == "かいりきバサミ" and stat == "atk":
            return 0
        if tgt_ab == "はとむね" and stat == "def":
            return 0
        if tgt_ab == "ミラーアーマー" and source is not None and not source.is_fainted:
            apply_stat_change(source, stat, eff_delta, source=target, is_opponent_effect=False)
            return 0

    attr = f"{stat}_rank"
    cur = getattr(target, attr, 0)
    nxt = max(-6, min(6, cur + eff_delta))
    actual = nxt - cur
    setattr(target, attr, nxt)

    if is_opponent_effect and actual < 0:
        if target.ability == "まけんき":
            apply_stat_change(target, "atk", 2, source=target, is_opponent_effect=False)
        elif target.ability == "かちき":
            apply_stat_change(target, "spa", 2, source=target, is_opponent_effect=False)

    # 相手の能力上昇に反応する「びんじょう」
    if not is_opponent_effect and actual > 0 and source is not None and source is not target:
        if source.ability == "びんじょう" and not source.is_fainted:
            apply_stat_change(source, stat, actual, source=source, is_opponent_effect=False)

    return actual


# =============================================================================
# 登場時・交代時フック
# =============================================================================
def on_switch_in_ability(db, team, opp_team, field) -> None:
    p = team.active
    opp = opp_team.active
    if p.is_fainted:
        return

    # トレース（相手の特性をコピー）
    if p.ability == "トレース" and not opp.is_fainted and opp.ability not in ("トレース", "ばけのかわ", "バトルスイッチ", "マイティチェンジ", "かわりもの"):
        p.ability = opp.ability

    # かわりもの（メタモン変身：HP以外のステータス・性格・ランク・技・特性をコピー）
    if p.ability == "かわりもの" and not opp.is_fainted and opp.sub_hp <= 0:
        if getattr(opp, "_imposter_orig", None) is None and opp.ability != "かわりもの":
            if getattr(p, "_imposter_orig", None) is None:
                setattr(
                    p,
                    "_imposter_orig",
                    (
                        p.master,
                        p.ability,
                        tuple(p.moves),
                        p.ev_atk,
                        p.ev_def,
                        p.ev_spa,
                        p.ev_spd,
                        p.ev_spe,
                        p.nature_up,
                        p.nature_down,
                    ),
                )
            p.master = opp.master
            p.ability = opp.ability
            p.moves = list(opp.moves)
            p.ev_atk, p.ev_def = opp.ev_atk, opp.ev_def
            p.ev_spa, p.ev_spd, p.ev_spe = opp.ev_spa, opp.ev_spd, opp.ev_spe
            p.nature_up, p.nature_down = opp.nature_up, opp.nature_down
            p.atk_rank, p.def_rank = opp.atk_rank, opp.def_rank
            p.spa_rank, p.spd_rank, p.spe_rank = opp.spa_rank, opp.spd_rank, opp.spe_rank
            if hasattr(opp, "_override_type"):
                setattr(p, "_override_type", getattr(opp, "_override_type"))
            # コピーした登場時特性（いかく・天候など）をそのまま発動させる
        else:
            return

    # いかく（せいしんりょく・きもったま・どんかん・マイペース・ばんけん・びびり対応）
    if p.ability == "いかく" and not opp.is_fainted and opp.sub_hp <= 0:
        if opp.ability == "ばんけん":
            apply_stat_change(opp, "atk", 1, source=p, is_opponent_effect=False)
        elif opp.ability not in ("せいしんりょく", "きもったま", "どんかん", "マイペース"):
            changed = apply_stat_change(opp, "atk", -1, source=p, is_opponent_effect=True)
            if changed < 0 and opp.ability == "びびり":
                apply_stat_change(opp, "spe", 1, source=opp, is_opponent_effect=False)

    # ダウンロード
    elif p.ability == "ダウンロード" and not opp.is_fainted:
        if opp.master.base_def <= opp.master.base_spd:
            apply_stat_change(p, "atk", 1, source=opp, is_opponent_effect=False)
        else:
            apply_stat_change(p, "spa", 1, source=opp, is_opponent_effect=False)

    # とくじょう（メガシャリタツ：特攻+1）
    elif p.ability == "とくじょう":
        apply_stat_change(p, "spa", 1, source=opp, is_opponent_effect=False)

    # ぎたい（フィールドに応じてタイプ変化）
    elif p.ability == "ぎたい" and field.terrain:
        t_map = {"electric": "でんき", "grassy": "くさ", "psychic": "エスパー", "misty": "フェアリー"}
        new_tid = _tid(db, t_map.get(field.terrain, ""))
        if new_tid >= 0:
            setattr(p, "_override_type", new_tid)

    # スロースタート（5ターン攻撃・素早さ半減）
    if p.ability == "スロースタート":
        setattr(p, "_slow_start_turns", 5)

    # 交代直後フラグ（かそく初ターン無効・はりこみ判定用）
    setattr(p, "_just_switched_in", True)


def on_switch_out_ability(p) -> None:
    if p.is_fainted:
        return
    if p.ability == "さいせいりょく":
        p.current_hp = min(p.max_hp, p.current_hp + max(1, p.max_hp // 3))
    elif p.ability == "しぜんかいふく":
        p.status = None
    elif p.ability == "マイティチェンジ":
        setattr(p, "_hero_form", True)
    setattr(p, "_protean_used", False)
    setattr(p, "_override_type", None)
    orig = getattr(p, "_imposter_orig", None)
    if orig is not None:
        (
            p.master,
            p.ability,
            orig_moves,
            p.ev_atk,
            p.ev_def,
            p.ev_spa,
            p.ev_spd,
            p.ev_spe,
            p.nature_up,
            p.nature_down,
        ) = orig
        p.moves = list(orig_moves)
        setattr(p, "_imposter_orig", None)


# =============================================================================
# ダメージ計算・技タイプ補正フック
# =============================================================================
def get_effective_move_type_and_mult(db, atk, move) -> Tuple[int, float]:
    """スキン系・うるおいボイス・へんげんじざい／リベロのタイプ変化と威力補正を返す"""
    m_type = move.type_id
    mult = 1.0
    t_norm = _tid(db, "ノーマル")

    if atk.ability in SKIN_ABILITIES and m_type == t_norm:
        m_type = _tid(db, SKIN_ABILITIES[atk.ability])
        mult *= 1.2
    elif atk.ability == "うるおいボイス" and move.name in SOUND_MOVES:
        m_type = _tid(db, "みず")

    if atk.ability in ("へんげんじざい", "リベロ") and not getattr(atk, "_protean_used", False):
        setattr(atk, "_override_type", m_type)
        setattr(atk, "_protean_used", True)

    return m_type, mult


def modify_damage_ext(
    db,
    atk,
    dfn,
    atk_team,
    move,
    move_type: int,
    base_dmg: float,
    eff: float,
    field,
    acted_second: bool = False,
) -> float:
    """特性によるダメージ倍率補正を一括適用する"""
    dmg = base_dmg
    is_phys = "物理" in move.category
    contact = is_contact_move(atk, move)
    dfn_ab = _eff_dfn_ability(atk, dfn)

    # 1. 無効系特性
    if move_type == _tid(db, "じめん") and dfn_ab == "どしょく":
        return 0.0
    if move.name in SOUND_MOVES and dfn_ab == "ぼうおん":
        return 0.0
    if move.name in BULLET_MOVES and dfn_ab == "ぼうだん":
        return 0.0
    if move.priority > 0 and dfn_ab in ("じょおうのいげん", "テイルアーマー"):
        return 0.0

    # 2. 攻撃側の火力補正
    if atk.ability == "こんじょう" and is_phys and atk.status is not None:
        dmg *= 1.5
    if atk.ability == "どくぼうそう" and is_phys and atk.status in ("どく", "もうどく"):
        dmg *= 1.5
    if atk.ability == "はりきり" and is_phys:
        dmg *= 1.5
    if atk.ability == "ちからずく" and move.effect_code not in ("", "NONE"):
        dmg *= 1.3
    if atk.ability == "すてみ" and move.name in RECOIL_MOVES:
        dmg *= 1.2
    if atk.ability == "がんじょうあご" and move.name in BITE_MOVES:
        dmg *= 1.5
    if atk.ability == "てつのこぶし" and move.name in PUNCH_MOVES:
        dmg *= 1.2
    if atk.ability == "メガランチャー" and move.name in PULSE_MOVES:
        dmg *= 1.5
    if atk.ability == "きれあじ" and move.name in SLICE_MOVES:
        dmg *= 1.5
    if atk.ability == "パンクロック" and move.name in SOUND_MOVES:
        dmg *= 1.3
    if atk.ability == "アナライズ" and acted_second:
        dmg *= 1.3
    if atk.ability == "はりこみ" and getattr(dfn, "_just_switched_in", False):
        dmg *= 2.0
    if atk.ability == "スロースタート" and is_phys and getattr(atk, "_slow_start_turns", 0) > 0:
        dmg *= 0.5
    if atk.ability == "サンパワー" and not is_phys and field.weather == "sun":
        dmg *= 1.5
    if atk.ability == "すなのちから" and field.weather == "sand" and move_type in (_tid(db, "いわ"), _tid(db, "じめん"), _tid(db, "はがね")):
        dmg *= 1.3
    if atk.ability == "すいほう" and move_type == _tid(db, "みず"):
        dmg *= 2.0
    if atk.ability == "トランジスタ" and move_type == _tid(db, "でんき"):
        dmg *= 1.3
    if atk.ability == "りゅうのあぎと" and move_type == _tid(db, "ドラゴン"):
        dmg *= 1.5
    if atk.ability == "はがねのせいしん" and move_type == _tid(db, "はがね"):
        dmg *= 1.5
    if atk.ability == "ほのおのたてがみ" and move_type == _tid(db, "ほのお"):
        dmg *= 1.5
    if atk.ability == "フェアリーオーラ" and move_type == _tid(db, "フェアリー"):
        dmg *= 1.33
    if atk.ability == "メガソーラー" and move_type == _tid(db, "ほのお") and field.weather != "sun":
        dmg *= 1.5
    if move.name in ("ソーラービーム", "ソーラーブレード") and atk.ability != "メガソーラー" and field.weather in ("rain", "sand", "snow"):
        dmg *= 0.5
    if atk.ability == "スキルリンク" and move.name in MULTI_HIT_MOVES:
        dmg *= 1.5
    if atk.ability == "そうだいしょう":
        fainted = sum(1 for m in atk_team.members if m.is_fainted)
        dmg *= (1.0 + 0.1 * min(5, fainted))
    if atk.ability == "ひとでなし" and dfn.status in ("どく", "もうどく"):
        dmg *= 1.5
    if atk.ability in PINCH_ABILITIES and atk.current_hp * 3 <= atk.max_hp:
        if move_type == _tid(db, PINCH_ABILITIES[atk.ability]):
            dmg *= 1.5
    if getattr(atk, "_flash_fire_boost", False) and move_type == _tid(db, "ほのお"):
        dmg *= 1.5
    if getattr(atk, "_charged_boost", False) and move_type == _tid(db, "でんき"):
        dmg *= 2.0
        setattr(atk, "_charged_boost", False)

    # 3. 防御側の耐久・軽減補正
    if dfn_ab == "あついしぼう" and move_type in (_tid(db, "ほのお"), _tid(db, "こおり")):
        dmg *= 0.5
    if dfn_ab in ("たいねつ", "すいほう") and move_type == _tid(db, "ほのお"):
        dmg *= 0.5
    if dfn_ab == "かんそうはだ" and move_type == _tid(db, "ほのお"):
        dmg *= 1.25
    if dfn_ab == "きよめのしお" and move_type == _tid(db, "ゴースト"):
        dmg *= 0.5
    if dfn_ab in ("ハードロック", "フィルター") and eff >= 2.0:
        dmg *= 0.75
    if dfn_ab == "ファーコート" and is_phys:
        dmg *= 0.5
    if dfn_ab == "はどうのぼうご" and contact:
        dmg *= 0.5
    if dfn_ab == "もふもふ":
        if contact:
            dmg *= 0.5
        if move_type == _tid(db, "ほのお"):
            dmg *= 2.0
    if dfn_ab == "パンクロック" and move.name in SOUND_MOVES:
        dmg *= 0.5
    if dfn_ab == "ふしぎなうろこ" and is_phys and dfn.status is not None:
        dmg *= 0.67
    if dfn_ab == "くさのけがわ" and is_phys and field.terrain == "grassy":
        dmg *= 0.67

    return dmg


# =============================================================================
# 命中後・被弾時・撃破時・ターン終了時フック
# =============================================================================
def on_hit_after_damage(
    db,
    atk,
    dfn,
    atk_team,
    def_team,
    move,
    move_type: int,
    dmg: int,
    field,
    rng: Optional[random.Random],
) -> None:
    """ダメージ処理後に発動する被弾・接触系特性"""
    if dmg <= 0:
        return
    is_phys = "物理" in move.category
    contact = is_contact_move(atk, move)

    # 接触時の防御側特性（さめはだ・ほのおのからだ・せいでんき・どくのトゲ・ぬめぬめ・ミイラ等）
    if contact and not atk.is_fainted and dfn.sub_hp <= 0:
        if dfn.ability == "さめはだ" and atk.ability != "マジックガード":
            atk.current_hp = max(0, atk.current_hp - max(1, atk.max_hp // 8))
        elif dfn.ability == "ほのおのからだ" and (rng is None or rng.random() < 0.30):
            if can_apply_status_ext(db, dfn, atk, "やけど", field):
                atk.status = "やけど"
        elif dfn.ability == "せいでんき" and (rng is None or rng.random() < 0.30):
            if can_apply_status_ext(db, dfn, atk, "まひ", field):
                atk.status = "まひ"
        elif dfn.ability == "どくのトゲ" and (rng is None or rng.random() < 0.30):
            if can_apply_status_ext(db, dfn, atk, "どく", field):
                atk.status = "どく"
        elif dfn.ability == "ぬめぬめ":
            apply_stat_change(atk, "spe", -1, source=dfn, is_opponent_effect=True)
        elif dfn.ability == "ミイラ":
            atk.ability = "ミイラ"
        elif dfn.ability == "さまようたましい":
            atk.ability, dfn.ability = dfn.ability, atk.ability
        elif dfn.ability == "ゆうばく" and dfn.is_fainted and atk.ability != "マジックガード":
            atk.current_hp = max(0, atk.current_hp - max(1, atk.max_hp // 4))

        # 攻撃側の接触特性（どくしゅ）
        if atk.ability == "どくしゅ" and not dfn.is_fainted and (rng is None or rng.random() < 0.30):
            if can_apply_status_ext(db, atk, dfn, "どく", field):
                dfn.status = "どく"

    # 被弾時の防御側特性（接触問わず）
    if not dfn.is_fainted and dfn.sub_hp <= 0:
        if dfn.ability == "じきゅうりょく":
            apply_stat_change(dfn, "def", 1, source=atk, is_opponent_effect=False)
        elif dfn.ability == "くだけるよろい" and is_phys:
            apply_stat_change(dfn, "def", -1, source=dfn, is_opponent_effect=False)
            apply_stat_change(dfn, "spe", 2, source=dfn, is_opponent_effect=False)
        elif dfn.ability == "どくげしょう" and is_phys:
            atk_team.toxic_spikes = min(2, atk_team.toxic_spikes + 1)
        elif dfn.ability == "すなはき":
            if field.weather != "sand" or field.weather_turns <= 0:
                _it = getattr(dfn, "item", None) or ""
                field.weather, field.weather_turns = "sand", (8 if "さらさらいわ" in _it else 5)
        elif dfn.ability == "こぼれダネ":
            if field.terrain != "grassy" or field.terrain_turns <= 0:
                _it = getattr(dfn, "item", None) or ""
                field.terrain, field.terrain_turns = "grassy", (8 if "グランドコート" in _it else 5)
        elif dfn.ability == "ねつこうかん" and move_type == _tid(db, "ほのお"):
            apply_stat_change(dfn, "atk", 1, source=dfn, is_opponent_effect=False)
        elif dfn.ability == "みずがため" and move_type == _tid(db, "みず"):
            apply_stat_change(dfn, "def", 2, source=dfn, is_opponent_effect=False)
        elif dfn.ability == "せいぎのこころ" and move_type == _tid(db, "あく"):
            apply_stat_change(dfn, "atk", 1, source=dfn, is_opponent_effect=False)
        elif dfn.ability == "びびり" and move_type in (_tid(db, "あく"), _tid(db, "ゴースト"), _tid(db, "むし")):
            apply_stat_change(dfn, "spe", 1, source=dfn, is_opponent_effect=False)
        elif dfn.ability == "でんきにかえる":
            setattr(dfn, "_charged_boost", True)
        elif dfn.ability == "とびだすハバネロ":
            if can_apply_status_ext(db, dfn, atk, "やけど", field):
                atk.status = "やけど"
        elif dfn.ability == "ぎゃくじょう" and dfn.current_hp * 2 <= dfn.max_hp and (dfn.current_hp + dmg) * 2 > dfn.max_hp:
            apply_stat_change(dfn, "spa", 1, source=dfn, is_opponent_effect=False)

    # とびだすなかみ（倒された時に残りHP分を相手へ）
    if dfn.is_fainted and dfn.ability == "とびだすなかみ" and not atk.is_fainted and atk.ability != "マジックガード":
        atk.current_hp = max(0, atk.current_hp - min(dmg, dfn.max_hp))


def on_ko_ability(atk, opp) -> None:
    """相手を倒した時に発動する特性（じしんかじょう・きずなへんげ・うなぎのぼり）"""
    if atk.is_fainted:
        return
    if atk.ability == "じしんかじょう":
        apply_stat_change(atk, "atk", 1, source=opp, is_opponent_effect=False)
    elif atk.ability == "きずなへんげ" and not getattr(atk, "_bond_used", False):
        apply_stat_change(atk, "atk", 1, source=opp, is_opponent_effect=False)
        apply_stat_change(atk, "spa", 1, source=opp, is_opponent_effect=False)
        apply_stat_change(atk, "spe", 1, source=opp, is_opponent_effect=False)
        setattr(atk, "_bond_used", True)
    elif atk.ability == "うなぎのぼり":
        best_stat = max(
            [("atk", atk.master.base_atk), ("def", atk.master.base_def), ("spa", atk.master.base_spa),
             ("spd", atk.master.base_spd), ("spe", atk.master.base_spe)],
            key=lambda kv: kv[1],
        )[0]
        apply_stat_change(atk, best_stat, 1, source=opp, is_opponent_effect=False)


def on_turn_end_ability(p, field, rng: Optional[random.Random]) -> None:
    """ターン終了時に発動する特性（かそく・ポイズンヒール・アイスボディ・あめうけざら・ムラっけ等）"""
    if p.is_fainted:
        return

    if p.ability == "かそく":
        if not getattr(p, "_just_switched_in", False):
            apply_stat_change(p, "spe", 1, source=p, is_opponent_effect=False)

    if p.ability == "ポイズンヒール" and p.status in ("どく", "もうどく"):
        p.current_hp = min(p.max_hp, p.current_hp + max(1, p.max_hp // 8))
    elif p.ability == "アイスボディ" and field.weather == "snow":
        p.current_hp = min(p.max_hp, p.current_hp + max(1, p.max_hp // 16))
    elif p.ability == "あめうけざら" and field.weather == "rain":
        p.current_hp = min(p.max_hp, p.current_hp + max(1, p.max_hp // 16))
    elif p.ability == "かんそうはだ":
        if field.weather == "rain":
            p.current_hp = min(p.max_hp, p.current_hp + max(1, p.max_hp // 8))
        elif field.weather == "sun":
            p.current_hp = max(0, p.current_hp - max(1, p.max_hp // 8))
    elif p.ability == "サンパワー" and field.weather == "sun":
        p.current_hp = max(0, p.current_hp - max(1, p.max_hp // 8))
    elif p.ability == "うるおいボディ" and field.weather == "rain":
        p.status = None
    elif p.ability == "だっぴ" and p.status is not None and rng is not None and rng.random() < 0.30:
        p.status = None
    elif p.ability == "ムラっけ" and rng is not None:
        stats = ["atk", "def", "spa", "spd", "spe"]
        up_st = rng.choice(stats)
        down_st = rng.choice([s for s in stats if s != up_st])
        apply_stat_change(p, up_st, 2, source=p, is_opponent_effect=False)
        apply_stat_change(p, down_st, -1, source=p, is_opponent_effect=False)

    # スロースタートの残りターン消化・交代直後フラグ解除
    ss = getattr(p, "_slow_start_turns", 0)
    if ss > 0:
        setattr(p, "_slow_start_turns", ss - 1)
    setattr(p, "_just_switched_in", False)