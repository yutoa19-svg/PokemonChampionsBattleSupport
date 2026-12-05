import sqlite3

conn = sqlite3.connect(r"d:\PokemonChampionsBattleSupport\app\src\main\assets\databases\pokemon_master.db")
c = conn.cursor()
c.execute("SELECT name, sql FROM sqlite_master WHERE type='table' ORDER BY name")
for name, sql in c.fetchall():
    print("===", name, "===")
    print(sql)
    print()

print("--- counts ---")
for t in [
    "types",
    "type_chart",
    "statuses",
    "abilities",
    "items",
    "natures",
    "moves",
    "pokemon",
    "pokemon_moves",
]:
    c.execute(f"SELECT COUNT(*) FROM {t}")
    print(t, c.fetchone()[0])

print("--- pragma pokemon ---")
c.execute("PRAGMA table_info(pokemon)")
for row in c.fetchall():
    print(row)

print("--- sample pokemon ---")
c.execute("SELECT * FROM pokemon LIMIT 2")
print([d[0] for d in c.description])
for row in c.fetchall():
    print(row)

print("--- pragma moves ---")
c.execute("PRAGMA table_info(moves)")
for row in c.fetchall():
    print(row)

print("--- sample moves ---")
c.execute("SELECT * FROM moves LIMIT 2")
print([d[0] for d in c.description])
for row in c.fetchall():
    print(row)

print("--- pragma items ---")
c.execute("PRAGMA table_info(items)")
for row in c.fetchall():
    print(row)

print("--- sample items ---")
c.execute("SELECT * FROM items LIMIT 1")
print(c.fetchone())

print("--- sample natures ---")
c.execute("SELECT * FROM natures LIMIT 3")
print([d[0] for d in c.description])
for row in c.fetchall():
    print(row)

print("--- sample type_chart ---")
c.execute("SELECT * FROM type_chart LIMIT 3")
print(c.fetchall())

print("--- nullability check pokemon type2/ability ---")
c.execute(
    "SELECT COUNT(*) FROM pokemon WHERE type2_id IS NULL OR ability2_id IS NULL OR ability3_id IS NULL"
)
print("nullable fields present", c.fetchone()[0])
c.execute("SELECT pokemon_id, pokemon_name, type2_id, ability2_id, ability3_id, implemented FROM pokemon WHERE type2_id IS NULL LIMIT 3")
print(c.fetchall())
c.execute("SELECT DISTINCT implemented FROM pokemon")
print("implemented values", c.fetchall())
c.execute("SELECT typeof(weight_kg), weight_kg FROM pokemon LIMIT 3")
print("weight", c.fetchall())
c.execute("SELECT typeof(power), power, typeof(accuracy), accuracy, typeof(is_contact), is_contact, typeof(priority), priority FROM moves WHERE power IS NULL OR accuracy IS NULL LIMIT 5")
print("nullable moves", c.fetchall())
c.execute("SELECT power, accuracy, is_contact, priority FROM moves LIMIT 3")
print("moves sample values", c.fetchall())
c.execute("PRAGMA table_info(type_chart)")
print("type_chart info", c.fetchall())
c.execute("SELECT typeof(multiplier), multiplier FROM type_chart LIMIT 5")
print("multipliers", c.fetchall())
c.execute("SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='room_master_table'")
print("room table", c.fetchone())
c.execute("PRAGMA user_version")
print("user_version", c.fetchone())
