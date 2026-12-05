import sqlite3

DB_PATH = "app/src/main/assets/databases/pokemon_master.db"

MISSING_ITEMS = [
    # (item_id, item_name, effect_code, fling_power, fling_effect, description)
    (800150, "ちからのハチマキ", "MOVE_CAT_MULT:PHYSICAL:1.1", 10, "NONE", "物理技の威力が1.1倍になる。"),
    (800151, "ものしりメガネ", "MOVE_CAT_MULT:SPECIAL:1.1", 10, "NONE", "特殊技の威力が1.1倍になる。"),
    (800152, "ひかりのこな", "FOE_ACC_MULT:0.9", 10, "NONE", "自分に対し相手の使う技の命中率が0.9倍になる。"),
    (800153, "オレンのみ", "BERRY_HEAL_FLAT:10:0.5", 10, "NONE", "残りHPが最大HPの1/2以下になった時10回復する。1度使うとその対戦中は無くなる。"),
    (800154, "オッカのみ", "BERRY_RESIST:FIRE:0.5", 10, "NONE", "効果バツグンのほのおタイプの技を受けた時ダメージが半減する。1度使うとその対戦中は無くなる。"),
    (800155, "イトケのみ", "BERRY_RESIST:WATER:0.5", 10, "NONE", "効果バツグンのみずタイプの技を受けた時ダメージが半減する。1度使うとその対戦中は無くなる。"),
    (800156, "ソクノのみ", "BERRY_RESIST:ELECTRIC:0.5", 10, "NONE", "効果バツグンのでんきタイプの技を受けた時ダメージが半減する。1度使うとその対戦中は無くなる。"),
    (800157, "リンドのみ", "BERRY_RESIST:GRASS:0.5", 10, "NONE", "効果バツグンのくさタイプの技を受けた時ダメージが半減する。1度使うとその対戦中は無くなる。"),
    (800158, "ヤチェのみ", "BERRY_RESIST:ICE:0.5", 10, "NONE", "効果バツグンのこおりタイプの技を受けた時ダメージが半減する。1度使うとその対戦中は無くなる。"),
    (800159, "ヨプのみ", "BERRY_RESIST:FIGHTING:0.5", 10, "NONE", "効果バツグンのかくとうタイプの技を受けた時ダメージが半減する。1度使うとその対戦中は無くなる。"),
    (800160, "ビアーのみ", "BERRY_RESIST:POISON:0.5", 10, "NONE", "効果バツグンのどくタイプの技を受けた時ダメージが半減する。1度使うとその対戦中は無くなる。"),
    (800161, "シュカのみ", "BERRY_RESIST:GROUND:0.5", 10, "NONE", "効果バツグンのじめんタイプの技を受けた時ダメージが半減する。1度使うとその対戦中は無くなる。"),
    (800162, "バコウのみ", "BERRY_RESIST:FLYING:0.5", 10, "NONE", "効果バツグンのひこうタイプの技を受けた時ダメージが半減する。1度使うとその対戦中は無くなる。"),
    (800163, "ウタンのみ", "BERRY_RESIST:PSYCHIC:0.5", 10, "NONE", "効果バツグンのエスパータイプの技を受けた時ダメージが半減する。1度使うとその対戦中は無くなる。"),
    (800164, "タンガのみ", "BERRY_RESIST:BUG:0.5", 10, "NONE", "効果バツグンのむしタイプの技を受けた時ダメージが半減する。1度使うとその対戦中は無くなる。"),
    (800165, "ヨロギのみ", "BERRY_RESIST:ROCK:0.5", 10, "NONE", "効果バツグンのいわタイプの技を受けた時ダメージが半減する。1度使うとその対戦中は無くなる。"),
    (800166, "カシブのみ", "BERRY_RESIST:GHOST:0.5", 10, "NONE", "効果バツグンのゴーストタイプの技を受けた時ダメージが半減する。1度使うとその対戦中は無くなる。"),
    (800167, "ハバンのみ", "BERRY_RESIST:DRAGON:0.5", 10, "NONE", "効果バツグンのドラゴンタイプの技を受けた時ダメージが半減する。1度使うとその対戦中は無くなる。"),
    (800168, "ナモのみ", "BERRY_RESIST:DARK:0.5", 10, "NONE", "効果バツグンのあくタイプの技を受けた時ダメージが半減する。1度使うとその対戦中は無くなる。"),
    (800169, "リリバのみ", "BERRY_RESIST:STEEL:0.5", 10, "NONE", "効果バツグンのはがねタイプの技を受けた時ダメージが半減する。1度使うとその対戦中は無くなる。"),
    (800170, "ロゼルのみ", "BERRY_RESIST:FAIRY:0.5", 10, "NONE", "効果バツグンのフェアリータイプの技を受けた時ダメージが半減する。1度使うとその対戦中は無くなる。"),
    (800171, "ホズのみ", "BERRY_RESIST:NORMAL:0.5", 10, "NONE", "ノーマルタイプの技を受けた時ダメージが半減する。1度使うとその対戦中は無くなる。")
]

conn = sqlite3.connect(DB_PATH)
cur = conn.cursor()
cur.executemany(
    "INSERT OR REPLACE INTO items (item_id, item_name, effect_code, fling_power, fling_effect, description) VALUES (?, ?, ?, ?, ?, ?)",
    MISSING_ITEMS
)
conn.commit()
total = cur.execute("SELECT COUNT(*) FROM items").fetchone()[0]
conn.close()

print(f"22件を追加しました。更新後の総道具数: {total}件")
