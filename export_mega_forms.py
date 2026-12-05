import json
import sys
from pathlib import Path
import pandas as pd


def convert_excel_to_mega_json(excel_path: str, output_path: str) -> None:
    xls = pd.ExcelFile(excel_path)
    df = pd.read_excel(excel_path, sheet_name=xls.sheet_names[0])

    # 1行目（index=0）がヘッダー行、A〜P列（0..15）が基本情報
    headers = [str(c).strip() for c in df.iloc[0, :16].tolist()]
    body = df.iloc[1:, :16].copy()
    body.columns = headers

    def to_int_or_none(value):
        if pd.isna(value):
            return None
        text = str(value).strip()
        if text in ("", "ー", "-", "―", "None", "nan"):
            return None
        return int(float(text))

    mega_rows = body[body["姿違い名"].astype(str).str.contains("メガ", na=False)]
    records = []

    for _, row in mega_rows.iterrows():
        form_id = to_int_or_none(row["ポケモン番号"])
        name = str(row["ポケモン名"]).strip() if not pd.isna(row["ポケモン名"]) else ""
        form_name = str(row["姿違い名"]).strip() if not pd.isna(row["姿違い名"]) else ""
        if form_id is None or not name:
            continue

        # 必須のタイプ1・種族値が未入力の途中行は安全にスキップ
        type1_id = to_int_or_none(row["タイプ1"])
        base_hp = to_int_or_none(row["H"])
        base_atk = to_int_or_none(row["A"])
        base_def = to_int_or_none(row["B"])
        base_spa = to_int_or_none(row["C"])
        base_spd = to_int_or_none(row["D"])
        base_spe = to_int_or_none(row["S"])
        if None in (type1_id, base_hp, base_atk, base_def, base_spa, base_spd, base_spe):
            continue

        # 「メガシンカX」→ "X"、「メガシンカZ」→ "Z"、「メガシンカ」→ ""
        variant = (
            form_name.replace("メガシンカ", "")
            .replace("メガ", "")
            .strip()
            .upper()
            .translate(str.maketrans("ＸＹＺ", "XYZ"))
        )

        records.append(
            {
                "formPokemonId": form_id,
                "baseDexNo": form_id % 10000,
                "pokemonName": name,
                "formName": form_name,
                "variant": variant,
                "implemented": to_int_or_none(row["実装"]) == 1,
                "type1Id": type1_id,
                "type2Id": to_int_or_none(row["タイプ2"]),
                "ability1Id": to_int_or_none(row["特性1"]),
                "baseHp": base_hp,
                "baseAtk": base_atk,
                "baseDef": base_def,
                "baseSpa": base_spa,
                "baseSpd": base_spd,
                "baseSpe": base_spe,
            }
        )

    out = Path(output_path)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(records, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"出力完了: {len(records)} 件 -> {out}")


if __name__ == "__main__":
    excel_file = sys.argv[1] if len(sys.argv) > 1 else "ポケモンファイル(姿違い).xlsx"
    out_file = sys.argv[2] if len(sys.argv) > 2 else "app/src/main/assets/mega_forms.json"
    convert_excel_to_mega_json(excel_file, out_file)