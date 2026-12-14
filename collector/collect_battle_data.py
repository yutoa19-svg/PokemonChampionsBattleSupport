import argparse
import json
import re
import subprocess
import sys
import time
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Set, Tuple


BASE_DIR = Path(__file__).resolve().parent
WORK_DIR = BASE_DIR / "work"
OUTPUT_DIR = BASE_DIR / "output"
DEFAULT_CONFIG_PATH = BASE_DIR / "streamers_config.json"
DEFAULT_COOKIES_PATH = WORK_DIR / "cookies.txt"
DEFAULT_PROCESSED_PATH = WORK_DIR / "processed_videos.json"
DEFAULT_OUTPUT_PATH = OUTPUT_DIR / "collected_matches.jsonl"

# BattleScreenRoi.kt 準拠の正規化矩形領域: (top, bottom, left, right)
ROI_CONFIG: Dict[str, Tuple[float, float, float, float]] = {
    "center_banner": (0.16, 0.72, 0.22, 0.78),
    "result_left": (0.44, 0.74, 0.12, 0.44),
    "result_right": (0.44, 0.74, 0.56, 0.88),
    "ally_name": (0.898, 0.939, 0.125, 0.223),
    "ally_hp": (0.955, 1.000, 0.148, 0.245),
    "ally_status": (0.880, 1.000, 0.110, 0.270),
    "ally_popup": (0.320, 0.520, 0.030, 0.340),
    "opp_name": (0.047, 0.089, 0.798, 0.897),
    "opp_hp": (0.105, 0.153, 0.835, 0.920),
    "opp_status": (0.020, 0.160, 0.780, 0.940),
    "opp_popup": (0.320, 0.520, 0.660, 0.970),
    "moves": (0.220, 0.950, 0.780, 0.960),
    "command_yousu": (0.312, 0.368, 0.795, 0.945),
    "battle_log": (0.680, 0.920, 0.160, 0.740),
    "selection_player_team": (0.140, 0.830, 0.120, 0.310),
    "selection_opp_name": (0.080, 0.130, 0.750, 0.900),
    "selection_waiting": (0.880, 0.960, 0.195, 0.320),
    "selection_full": (0.140, 0.870, 0.120, 0.900),
}

SELECTION_PLAYER_SLOTS: List[Tuple[float, float, float, float]] = [
    (0.195, 0.295, 0.190, 0.325),
    (0.310, 0.410, 0.190, 0.325),
    (0.425, 0.525, 0.190, 0.325),
    (0.540, 0.640, 0.190, 0.325),
    (0.655, 0.755, 0.190, 0.325),
    (0.770, 0.870, 0.190, 0.325),
]

SELECTION_OPPONENT_ICON_SLOTS: List[Tuple[float, float, float, float]] = [
    (0.195, 0.295, 0.698, 0.758),
    (0.310, 0.410, 0.698, 0.758),
    (0.425, 0.525, 0.698, 0.758),
    (0.540, 0.640, 0.698, 0.758),
    (0.655, 0.755, 0.698, 0.758),
    (0.770, 0.870, 0.698, 0.758),
]

SELECTION_OPPONENT_TYPE_SLOTS: List[
    Tuple[Tuple[float, float, float, float], Tuple[float, float, float, float]]
] = [
    (
        (t + 0.022, b - 0.022, 0.766, 0.800),
        (t + 0.022, b - 0.022, 0.803, 0.837),
    )
    for (t, b, _, _) in SELECTION_OPPONENT_ICON_SLOTS
]

KNOWN_POKEMON_NAMES: Set[str] = {
    "サーフゴー", "ロトム", "ガブリアス", "カイリュー", "ミミッキュ", "ドラパルト",
    "マスカーニャ", "ラウドボーン", "ウェーニバル", "セグレイブ", "ハッサム", "ウルガモス",
    "ニンフィア", "ブラッキー", "エーフィ", "ゲンガー", "バンギラス", "ドドゲザン",
    "パオジアン", "ディンルー", "チオンジェン", "イーユイ", "テツノツツミ", "テツノカイナ",
    "ハバタクカミ", "コノヨザル", "イッカネズミ", "キョジオーン", "アーマーガア", "ヌメルゴン",
    "クレベース", "ペリッパー", "コータス", "イエッサン", "ブリジュラス", "タケルライコ",
    "ウネルミナモ", "オーガポン", "ガチグマ",
}

POKEMON_CHAMPIONS_INCLUDE_KEYWORDS: List[str] = [
    "ポケモンチャンピオンズ", "ポケチャン", "pokemon champions",
    "ランクマ", "ランクマッチ", "チャンピオン級", "マスボ", "レギュm", "シーズンm",
]

DEFAULT_EXCLUDE_KEYWORDS: List[str] = [
    "メン限", "メンバー限定", "members only", "members-only",
    "雑談", "フリ~チャット", "フリートーク", "スケジュール", "グッズ",
    "ゼルダの伝説", "時のオカリナ", "スプラ", "splatoon", "ark",
    "bloodborne", "ブラッドボーン", "トルネコ", "last of us", "ラスト オブ アス",
    "pokemon masters", "ポケモンマスターズ", "ポケマス", "ポケモンスタジアム", "ポケスタ",
]

UI_NOISE_WORDS: Set[str] = {
    "様子を見る", "技の説明", "戻る", "ばつぐん", "こうかあり",
    "こうかいまひとつ", "こうかなし", "command", "win", "lose", "選出", "待機中",
}


def load_json(path: Path, default: Any) -> Any:
    if not path.exists():
        return default
    with path.open("r", encoding="utf-8") as f:
        return json.load(f)


def save_json(path: Path, data: Any) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)


def is_pokemon_champions_stream(
    title: str,
    extra_include: Optional[List[str]] = None,
    extra_exclude: Optional[List[str]] = None,
    strict_pokemon_only: bool = True,
) -> bool:
    normalized = re.sub(r"\s+", " ", (title or "").strip()).lower()
    if not normalized:
        return False

    excludes = [k.lower() for k in DEFAULT_EXCLUDE_KEYWORDS]
    if extra_exclude:
        excludes.extend(k.lower() for k in extra_exclude if k)

    if any(kw in normalized for kw in excludes):
        return False

    if not strict_pokemon_only:
        return True

    includes = [k.lower() for k in POKEMON_CHAMPIONS_INCLUDE_KEYWORDS]
    if extra_include:
        includes.extend(k.lower() for k in extra_include if k)

    return any(kw in normalized for kw in includes)


def build_yt_dlp_base_cmd(cookies_path: Optional[Path]) -> List[str]:
    cmd: List[str] = [
        sys.executable,
        "-m",
        "yt_dlp",
        "--js-runtimes",
        "node",
        "--remote-components",
        "ejs:github",
        "--sleep-requests",
        "1",
        "--no-warnings",
    ]
    if cookies_path and cookies_path.exists() and cookies_path.stat().st_size > 0:
        cmd.extend(["--cookies", str(cookies_path)])
    return cmd


def fetch_recent_videos(
    channel_url: str,
    cookies_path: Optional[Path],
    days: int = 30,
    max_items: int = 30,
) -> List[Dict[str, Any]]:
    cutoff = datetime.now(timezone.utc) - timedelta(days=days)
    cutoff_str = cutoff.strftime("%Y%m%d")

    cmd = build_yt_dlp_base_cmd(cookies_path) + [
        "--flat-playlist",
        "--dump-single-json",
        "--playlist-end",
        str(max_items),
        channel_url,
    ]

    res = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if res.returncode != 0:
        tail_err = (res.stderr or "").strip().splitlines()[-3:]
        print(f"[WARN] 一覧取得失敗 ({channel_url}): {' | '.join(tail_err)}")
        return []

    try:
        data = json.loads(res.stdout)
    except json.JSONDecodeError:
        return []

    entries = data.get("entries") or []
    videos: List[Dict[str, Any]] = []
    for entry in entries:
        if not isinstance(entry, dict):
            continue
        vid = entry.get("id")
        if not vid:
            continue
        title = entry.get("title") or ""
        upload_date = entry.get("upload_date") or ""
        if upload_date and len(upload_date) == 8 and upload_date < cutoff_str:
            continue
        url = entry.get("webpage_url") or entry.get("url") or f"https://www.youtube.com/watch?v={vid}"
        if not str(url).startswith("http"):
            url = f"https://www.youtube.com/watch?v={vid}"
        videos.append(
            {
                "id": vid,
                "title": title,
                "upload_date": upload_date or datetime.now(timezone.utc).strftime("%Y%m%d"),
                "url": url,
            }
        )
    return videos


def download_video_only(
    video_url: str,
    out_template: Path,
    cookies_path: Optional[Path],
) -> Tuple[Optional[Path], str]:
    out_template.parent.mkdir(parents=True, exist_ok=True)
    cmd = build_yt_dlp_base_cmd(cookies_path) + [
        "-f",
        "bestvideo[height<=720][ext=mp4]/bestvideo[height<=720]/bestvideo/best[height<=720]",
        "--no-playlist",
        "-o",
        str(out_template),
        video_url,
    ]

    res = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if res.returncode != 0:
        stderr_text = res.stderr or ""
        stderr_lower = stderr_text.lower()
        tail_err = stderr_text.strip().splitlines()[-4:]
        if tail_err:
            print(f"[ERR] yt-dlp詳細: {' / '.join(tail_err)}")

        if "members-only content" in stderr_lower or "join this channel to get access" in stderr_lower:
            return None, "members_only"
        if "confirm you" in stderr_lower and "not a bot" in stderr_lower:
            return None, "bot_check"
        return None, "failed"

    stem = out_template.with_suffix("").name
    matches = sorted(out_template.parent.glob(f"{stem}.*"))
    valid_matches = [p for p in matches if not p.name.endswith(".part") and not p.name.endswith(".ytdl")]
    if valid_matches:
        return valid_matches[0], "ok"
    return None, "failed"


def _crop_rect(frame: Any, rect: Tuple[float, float, float, float]) -> Any:
    h, w = frame.shape[:2]
    y1_r, y2_r, x1_r, x2_r = rect
    y1 = max(0, min(h, int(h * y1_r)))
    y2 = max(y1 + 1, min(h, int(h * y2_r)))
    x1 = max(0, min(w, int(w * x1_r)))
    x2 = max(x1 + 1, min(w, int(w * x2_r)))
    return frame[y1:y2, x1:x2]


def _crop_roi(frame: Any, roi_key: str) -> Any:
    return _crop_rect(frame, ROI_CONFIG[roi_key])


def _ocr_texts(ocr_engine: Any, img: Any) -> List[str]:
    if img is None or getattr(img, "size", 0) == 0:
        return []
    res, _ = ocr_engine(img)
    if not res:
        return []
    out: List[str] = []
    for item in res:
        txt = (item[1] or "").strip()
        if txt:
            out.append(txt)
    return out


def _clean_text(text: str) -> Optional[str]:
    cleaned = re.sub(r"\s*/\s*\d+$", "", text.strip())
    cleaned = re.sub(r"^\d+$", "", cleaned).strip()
    if len(cleaned) < 2:
        return None
    if cleaned.lower() in UI_NOISE_WORDS:
        return None
    if re.fullmatch(r"[0-9.,:%/+\-~<>!?・…]+", cleaned):
        return None
    return cleaned


def _extract_type_hints(texts: List[str]) -> List[str]:
    type_words = {
        "ノーマル", "ほのお", "みず", "でんき", "くさ", "こおり", "かくとう", "どく",
        "じめん", "ひこう", "エスパー", "むし", "いわ", "ゴースト", "ドラゴン",
        "あく", "はがね", "フェアリー",
    }
    found: List[str] = []
    for t in texts:
        for tw in type_words:
            if tw in t and tw not in found:
                found.append(tw)
    return found


def _compute_image_signature(img: Any) -> List[float]:
    import cv2

    if img is None or getattr(img, "size", 0) == 0:
        return []
    resized = cv2.resize(img, (64, 64), interpolation=cv2.INTER_AREA)
    hsv = cv2.cvtColor(resized, cv2.COLOR_BGR2HSV)
    hist = cv2.calcHist([hsv], [0, 1], None, [8, 4], [0, 180, 0, 256])
    cv2.normalize(hist, hist)
    return hist.flatten().tolist()


def _signature_similarity(sig_a: List[float], sig_b: List[float]) -> float:
    import numpy as np

    if not sig_a or not sig_b or len(sig_a) != len(sig_b):
        return 0.0
    a = np.asarray(sig_a, dtype=np.float32)
    b = np.asarray(sig_b, dtype=np.float32)
    denom = float(np.linalg.norm(a) * np.linalg.norm(b))
    if denom <= 1e-8:
        return 0.0
    return float(np.dot(a, b) / denom)


def _detect_selection_screen(ocr_engine: Any, frame: Any) -> List[str]:
    texts = _ocr_texts(ocr_engine, _crop_roi(frame, "selection_full"))
    joined = " ".join(texts)
    candidates: List[str] = []
    for t in texts:
        c = _clean_text(t)
        if c and len(c) <= 10 and c not in candidates:
            candidates.append(c)

    if ("選出" in joined or "待機中" in joined) and len(candidates) >= 6:
        return candidates[:12]
    if len(candidates) >= 12:
        return candidates[:12]
    return []


def _detect_match_result(ocr_engine: Any, frame: Any) -> Optional[str]:
    for key in ("result_left", "result_right", "center_banner"):
        for t in _ocr_texts(ocr_engine, _crop_roi(frame, key)):
            low = t.strip().lower()
            if low == "win" or "you win" in low or "勝利" in t:
                return "win"
            if low == "lose" or "you lose" in low or "敗北" in t:
                return "lose"
    return None


def extract_matches_from_video(
    video_path: Path,
    streamer_info: Dict[str, Any],
    video_meta: Dict[str, Any],
    idle_interval_sec: int = 20,
    battle_interval_sec: int = 2,
    known_pokemon: Optional[Set[str]] = None,
) -> List[Dict[str, Any]]:
    import cv2
    from rapidocr_onnxruntime import RapidOCR

    cap = cv2.VideoCapture(str(video_path))
    if not cap.isOpened():
        return []

    pokemon_dict = known_pokemon or KNOWN_POKEMON_NAMES
    ocr = RapidOCR()
    fps = cap.get(cv2.CAP_PROP_FPS) or 30.0

    in_battle = False
    next_sample_frame = 0
    frame_idx = 0

    current_pokemon_map: Dict[Tuple[str, str], Dict[str, Any]] = {}
    ally_visual_memory: List[Tuple[List[float], str, Set[str]]] = []
    nickname_to_species: Dict[str, str] = {}

    matches: List[Dict[str, Any]] = []
    now_iso = datetime.now(timezone.utc).isoformat()
    vdate = video_meta.get("upload_date") or datetime.now(timezone.utc).strftime("%Y%m%d")

    def reset_battle_state() -> None:
        nonlocal current_pokemon_map, ally_visual_memory, nickname_to_species
        current_pokemon_map = {}
        ally_visual_memory = []
        nickname_to_species = {}

    def ensure_entry(
        side: str,
        name: str,
        nickname: Optional[str] = None,
        types: Optional[List[str]] = None,
    ) -> Dict[str, Any]:
        key = (side, name)
        if key not in current_pokemon_map:
            current_pokemon_map[key] = {
                "moves": set(),
                "item": None,
                "ability": None,
                "nickname": nickname,
                "types": set(types or []),
            }
        else:
            if nickname and not current_pokemon_map[key]["nickname"]:
                current_pokemon_map[key]["nickname"] = nickname
            if types:
                current_pokemon_map[key]["types"].update(types)
        return current_pokemon_map[key]

    def resolve_ally_pokemon(raw_label: str, sprite_img: Any, type_hints: List[str]) -> Tuple[str, Optional[str]]:
        if raw_label in pokemon_dict:
            return raw_label, None

        if raw_label in nickname_to_species:
            return nickname_to_species[raw_label], raw_label

        sig = _compute_image_signature(sprite_img)
        type_set = set(type_hints)

        best_name: Optional[str] = None
        best_score = -1.0

        for mem_sig, mem_name, mem_types in ally_visual_memory:
            sim = _signature_similarity(sig, mem_sig)
            type_bonus = 0.15 if (type_set and mem_types and (type_set & mem_types)) else 0.0
            score = sim + type_bonus
            if score > best_score:
                best_score = score
                best_name = mem_name

        if best_name and best_score >= 0.72:
            nickname_to_species[raw_label] = best_name
            return best_name, raw_label

        return raw_label, raw_label

    def finalize_match(outcome: Optional[str]) -> None:
        pokemon_list: List[Dict[str, Any]] = []
        for (side, name), pdata in current_pokemon_map.items():
            item_dict: Dict[str, Any] = {
                "name": name,
                "side": side,
                "moves": sorted(pdata["moves"]),
                "item": pdata["item"],
                "ability": pdata["ability"],
            }
            if pdata["nickname"]:
                item_dict["nickname"] = pdata["nickname"]
            if pdata["types"]:
                item_dict["types"] = sorted(pdata["types"])
            pokemon_list.append(item_dict)

        if pokemon_list:
            rec: Dict[str, Any] = {
                "video_date": vdate,
                "collected_at": now_iso,
                "pokemon": pokemon_list,
            }
            if outcome:
                rec["result"] = outcome
            matches.append(rec)

        reset_battle_state()

    try:
        while True:
            ok, frame = cap.read()
            if not ok:
                break

            if frame_idx >= next_sample_frame:
                if not in_battle:
                    sel_candidates = _detect_selection_screen(ocr, frame)
                    if sel_candidates:
                        in_battle = True
                        reset_battle_state()
                        for cand in sel_candidates:
                            ensure_entry("opponent", cand)
                else:
                    ally_name_texts = _ocr_texts(ocr, _crop_roi(frame, "ally_name"))
                    opp_name_texts = _ocr_texts(ocr, _crop_roi(frame, "opp_name"))
                    moves_texts = _ocr_texts(ocr, _crop_roi(frame, "moves"))
                    ally_status_texts = _ocr_texts(ocr, _crop_roi(frame, "ally_status"))
                    opp_status_texts = _ocr_texts(ocr, _crop_roi(frame, "opp_status"))
                    sprite_roi = _crop_roi(frame, "ally_status")
                    type_hints = _extract_type_hints(ally_status_texts + opp_status_texts + moves_texts)

                    opp_ended_by_nickname = False
                    for t in opp_name_texts:
                        cand = _clean_text(t)
                        if cand and "%" not in cand and ":" not in cand and "/" not in cand:
                            if cand not in pokemon_dict:
                                ensure_entry("opponent", cand, nickname=cand, types=type_hints)
                                opp_ended_by_nickname = True
                            else:
                                ensure_entry("opponent", cand, types=type_hints)
                            break

                    if opp_ended_by_nickname:
                        finalize_match(None)
                        in_battle = False
                        next_sample_frame = frame_idx + max(1, int(fps * idle_interval_sec))
                        frame_idx += 1
                        continue

                    active_ally_name: Optional[str] = None
                    for t in ally_name_texts:
                        cand = _clean_text(t)
                        if cand and "%" not in cand and ":" not in cand and "/" not in cand:
                            resolved_name, nick = resolve_ally_pokemon(cand, sprite_roi, type_hints)
                            ensure_entry("self", resolved_name, nickname=nick, types=type_hints)
                            sig = _compute_image_signature(sprite_roi)
                            if sig:
                                ally_visual_memory.append((sig, resolved_name, set(type_hints)))
                            active_ally_name = resolved_name
                            break

                    if active_ally_name:
                        ally_entry = ensure_entry("self", active_ally_name, types=type_hints)
                        for t in moves_texts:
                            mv = _clean_text(t)
                            if mv:
                                ally_entry["moves"].add(mv)

                    outcome = _detect_match_result(ocr, frame)
                    if outcome is not None:
                        finalize_match(outcome)
                        in_battle = False

                interval_sec = battle_interval_sec if in_battle else idle_interval_sec
                next_sample_frame = frame_idx + max(1, int(fps * interval_sec))

            frame_idx += 1

        if in_battle:
            finalize_match(None)
    finally:
        cap.release()

    return matches


def collect_streamers(
    config_path: Path = DEFAULT_CONFIG_PATH,
    cookies_path: Path = DEFAULT_COOKIES_PATH,
    processed_path: Path = DEFAULT_PROCESSED_PATH,
    output_path: Path = DEFAULT_OUTPUT_PATH,
    streamer_filter: Optional[str] = None,
    days: int = 30,
    max_items: int = 30,
    sleep_sec: int = 20,
    idle_sec: int = 20,
    battle_sec: int = 2,
    force: bool = False,
    keep_video: bool = False,
    extractor_fn: Optional[Callable[[Path, Dict[str, Any], Dict[str, Any]], List[Dict[str, Any]]]] = None,
) -> int:
    config = load_json(config_path, {})
    streamers: List[Dict[str, Any]] = config.get("streamers", []) if isinstance(config, dict) else config
    processed: Set[str] = set(load_json(processed_path, []))
    output_path.parent.mkdir(parents=True, exist_ok=True)

    total_matches = 0
    dl_count = 0

    with output_path.open("a", encoding="utf-8") as out_f:
        for streamer in streamers:
            if not isinstance(streamer, dict):
                continue
            if streamer.get("enabled") is False:
                continue

            key = str(streamer.get("key") or streamer.get("id") or streamer.get("name") or "")
            name = str(streamer.get("name") or key)
            channel_url = streamer.get("channel_url") or streamer.get("url") or ""

            if streamer_filter and streamer_filter.lower() not in (key.lower(), name.lower()):
                continue
            if not channel_url:
                continue

            print(f"=== チェック中: {name} ({key}) [直近{days}日] ===")
            videos = fetch_recent_videos(channel_url, cookies_path=cookies_path, days=days, max_items=max_items)

            extra_include = streamer.get("title_include") or []
            extra_exclude = streamer.get("title_exclude") or []
            strict_pokemon_only = bool(streamer.get("strict_pokemon_only", True))

            for vid_info in videos:
                vid = vid_info["id"]
                title = vid_info["title"]
                date_str = vid_info["upload_date"]
                url = vid_info["url"]

                if not is_pokemon_champions_stream(
                    title=title,
                    extra_include=extra_include,
                    extra_exclude=extra_exclude,
                    strict_pokemon_only=strict_pokemon_only,
                ):
                    print(f"  [SKIP] 対象外タイトルのため除外: {title} ({vid})")
                    continue

                if not force and vid in processed:
                    print(f"  [SKIP] 処理済み: {title} ({vid})")
                    continue

                if dl_count > 0 and sleep_sec > 0:
                    print(f"  [WAIT] 連続アクセス回避のため {sleep_sec} 秒待機...")
                    time.sleep(sleep_sec)

                print(f"  [DL] {title} ({vid} / {date_str})")
                out_tmpl = WORK_DIR / f"{vid}.%(ext)s"
                downloaded_path, status = download_video_only(
                    url,
                    out_template=out_tmpl,
                    cookies_path=cookies_path,
                )
                dl_count += 1

                if status == "members_only":
                    print(f"  [SKIP] メンバー限定のため処理済みとしてスキップ: {vid}")
                    processed.add(vid)
                    save_json(processed_path, sorted(processed))
                    continue

                if status == "bot_check":
                    print(f"  [WARN] ボット判定が発生しました（{vid}）。待機時間を増やすか cookies.txt を更新してください。")
                    continue

                if not downloaded_path or not downloaded_path.exists():
                    print(f"  [WARN] ダウンロード失敗: {vid}")
                    continue

                try:
                    parse_fn = extractor_fn or (
                        lambda vp, st, vm: extract_matches_from_video(
                            vp, st, vm, idle_interval_sec=idle_sec, battle_interval_sec=battle_sec
                        )
                    )
                    matches = parse_fn(downloaded_path, streamer, vid_info)
                    for match in matches:
                        record = {
                            "streamer_key": key,
                            "streamer_name": name,
                            "video_id": vid,
                            "video_title": title,
                            "upload_date": date_str,
                            **match,
                        }
                        out_f.write(json.dumps(record, ensure_ascii=False) + "\n")
                        total_matches += 1

                    processed.add(vid)
                    save_json(processed_path, sorted(processed))
                    print(f"  [OK] {vid}: {len(matches)} 試合を抽出")
                finally:
                    if not keep_video and downloaded_path.exists():
                        try:
                            downloaded_path.unlink()
                        except OSError:
                            pass

    print(f"完了: 合計 {total_matches} 試合を {output_path} に保存しました。")
    return total_matches


def main() -> None:
    parser = argparse.ArgumentParser(description="ポケモンチャンピオンズ配信アーカイブ収集スクリプト")
    parser.add_argument("--config", type=Path, default=DEFAULT_CONFIG_PATH, help="配信者設定JSONパス")
    parser.add_argument("--cookies", type=Path, default=DEFAULT_COOKIES_PATH, help="Netscape形式 cookies.txt パス")
    parser.add_argument("--streamer", type=str, default=None, help="対象配信者キーまたは名前で絞り込み")
    parser.add_argument("--days", type=int, default=30, help="取得対象とする直近日数")
    parser.add_argument("--max-items", type=int, default=30, help="チャンネルごとに確認する最大動画数")
    parser.add_argument("--sleep-sec", type=int, default=20, help="動画ダウンロード間の待機秒数")
    parser.add_argument("--idle-sec", type=int, default=20, help="対戦開始前のキャプチャー間隔（秒）")
    parser.add_argument("--battle-sec", type=int, default=2, help="対戦中のキャプチャー間隔（秒）")
    parser.add_argument("--force", action="store_true", help="処理済み動画も再処理する")
    parser.add_argument("--keep-video", action="store_true", help="解析後もダウンロードした映像ファイルを残す")
    args = parser.parse_args()

    collect_streamers(
        config_path=args.config,
        cookies_path=args.cookies,
        streamer_filter=args.streamer,
        days=args.days,
        max_items=args.max_items,
        sleep_sec=args.sleep_sec,
        idle_sec=args.idle_sec,
        battle_sec=args.battle_sec,
        force=args.force,
        keep_video=args.keep_video,
    )


if __name__ == "__main__":
    main()