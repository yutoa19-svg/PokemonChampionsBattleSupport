import argparse
import datetime
import json
import shutil
from collections import defaultdict
from pathlib import Path
from typing import Any, Dict, List

BASE_DIR = Path(__file__).resolve().parent
INPUT_JSONL = BASE_DIR / "output" / "collected_matches.jsonl"
OUTPUT_JSON = BASE_DIR / "output" / "meta_priors.json"
APP_ASSETS_JSON = BASE_DIR.parent / "app" / "src" / "main" / "assets" / "meta_priors.json"

LOOKBACK_DAYS = 30
# 行動選択・使用率ベースは直近1か月でほぼ均一（30日前でも約0.64）
USAGE_DAILY_DECAY = 0.985
# 育成（持ち物・特性・技構成）は最近のデータを強く重視（1週間前0.48 / 30日前0.04）
BUILD_DAILY_DECAY = 0.90


def parse_days_ago(match: Dict[str, Any], today: datetime.date) -> int:
    vdate = match.get("video_date")
    if isinstance(vdate, str) and len(vdate) == 8 and vdate.isdigit():
        dt = datetime.datetime.strptime(vdate, "%Y%m%d").date()
        return max(0, (today - dt).days)
    collected_at = match.get("collected_at")
    if isinstance(collected_at, str) and len(collected_at) >= 10:
        dt = datetime.date.fromisoformat(collected_at[:10])
        return max(0, (today - dt).days)
    return 0


def build_priors(records: List[Dict[str, Any]]) -> List[Dict[str, Any]]:
    today = datetime.date.today()

    usage_weights: Dict[str, float] = defaultdict(float)
    build_weights: Dict[str, float] = defaultdict(float)
    sample_counts: Dict[str, int] = defaultdict(int)

    move_weights: Dict[str, Dict[str, float]] = defaultdict(lambda: defaultdict(float))
    item_weights: Dict[str, Dict[str, float]] = defaultdict(lambda: defaultdict(float))
    ability_weights: Dict[str, Dict[str, float]] = defaultdict(lambda: defaultdict(float))
    teammate_weights: Dict[str, Dict[str, float]] = defaultdict(lambda: defaultdict(float))

    for match in records:
        days_ago = parse_days_ago(match, today)
        if days_ago > LOOKBACK_DAYS:
            continue

        w_usage = USAGE_DAILY_DECAY ** days_ago
        w_build = BUILD_DAILY_DECAY ** days_ago

        by_side: Dict[str, List[Dict[str, Any]]] = defaultdict(list)
        for p in match.get("pokemon", []):
            name = p.get("name")
            if name:
                by_side[p.get("side", "opponent")].append(p)

        for _, team in by_side.items():
            names = [p["name"] for p in team]
            for p in team:
                name = p["name"]
                sample_counts[name] += 1
                usage_weights[name] += w_usage
                build_weights[name] += w_build

                for mv in set(p.get("moves", [])):
                    move_weights[name][mv] += w_build
                if p.get("item"):
                    item_weights[name][p["item"]] += w_build
                if p.get("ability"):
                    ability_weights[name][p["ability"]] += w_build
                for mate in names:
                    if mate != name:
                        teammate_weights[name][mate] += w_usage

    ranked = sorted(usage_weights.items(), key=lambda x: x[1], reverse=True)
    output: List[Dict[str, Any]] = []

    def top_and_rates(weight_map: Dict[str, float], denom: float, limit: int):
        sorted_items = sorted(weight_map.items(), key=lambda x: x[1], reverse=True)[:limit]
        keys = [k for k, _ in sorted_items]
        safe_denom = max(1e-6, denom)
        rates = {k: round((v / safe_denom) * 100.0, 1) for k, v in sorted_items}
        return keys, rates

    for rank_idx, (name, u_weight) in enumerate(ranked, start=1):
        b_weight = build_weights[name]
        top_moves, move_rates = top_and_rates(move_weights[name], b_weight, 10)
        top_items, item_rates = top_and_rates(item_weights[name], b_weight, 6)
        top_abilities, ability_rates = top_and_rates(ability_weights[name], b_weight, 3)
        top_mates, mate_rates = top_and_rates(teammate_weights[name], u_weight, 6)

        output.append({
            "rank": rank_idx,
            "pokemonName": name,
            "sampleCount": sample_counts[name],
            "topMoves": top_moves,
            "moveRates": move_rates,
            "topItems": top_items,
            "itemRates": item_rates,
            "topAbilities": top_abilities,
            "abilityRates": ability_rates,
            "topTeammates": top_mates,
            "teammateRates": mate_rates,
            "spreads": [],
        })

    return output


def main() -> None:
    parser = argparse.ArgumentParser(description="直近30日間の収集データから meta_priors.json を生成")
    parser.add_argument("--deploy", action="store_true", help="アプリの assets/meta_priors.json へ直接コピー")
    args = parser.parse_args()

    if not INPUT_JSONL.exists():
        print(f"入力ファイルがありません: {INPUT_JSONL}")
        return

    records: List[Dict[str, Any]] = []
    with INPUT_JSONL.open("r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if line:
                records.append(json.loads(line))

    priors = build_priors(records)
    OUTPUT_JSON.parent.mkdir(parents=True, exist_ok=True)
    with OUTPUT_JSON.open("w", encoding="utf-8") as f:
        json.dump(priors, f, ensure_ascii=False, indent=2)

    print(f"生成完了: 直近{LOOKBACK_DAYS}日間の {len(priors)}体分を {OUTPUT_JSON} に出力しました。")

    if args.deploy:
        APP_ASSETS_JSON.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(OUTPUT_JSON, APP_ASSETS_JSON)
        print(f"アプリ反映完了: {APP_ASSETS_JSON}")


if __name__ == "__main__":
    main()