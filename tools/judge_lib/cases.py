"""Random case generators for the random-input gate (D29.2).

Generators produce inputs only. Nothing here knows an expected result: real Forge executes the same
cases at judging time and its trace is the answer.

Every generator is stratified: a fixed list of branch situations always appears, in random order and
with random details, so a submission that only handles one branch fails with certainty.
"""

from __future__ import annotations

import random
import string
import uuid

# Block positions stay within +-ARENA_RADIUS of a per-judging random center, which the harness force-loads.
ARENA_RADIUS = 24

TEST_BLOCK = "rotcennoc_testmod:test_break_block"
TEST_TOOL = "rotcennoc_testmod:test_break_tool"
TEST_FUEL = "rotcennoc_testmod:test_fuel_remainder_item"
TEST_ATTR_TOOL = "rotcennoc_testmod:test_attr_tool"

ATTRIBUTES = (
    "minecraft:generic.attack_damage", "minecraft:generic.attack_speed", "minecraft:generic.armor",
    "minecraft:generic.armor_toughness", "minecraft:generic.max_health", "minecraft:generic.movement_speed",
    "minecraft:generic.knockback_resistance", "minecraft:generic.luck",
)
SLOTS = ("mainhand", "offhand", "feet", "legs", "chest", "head")


def rand_word(rng: random.Random, lo: int = 3, hi: int = 9) -> str:
    return "".join(rng.choice(string.ascii_lowercase) for _ in range(rng.randint(lo, hi)))


def rand_uuid(rng: random.Random) -> str:
    return str(uuid.UUID(int=rng.getrandbits(128), version=4))


def rand_player(rng: random.Random) -> dict:
    rest = string.ascii_letters + string.digits + "_"
    name = rng.choice(string.ascii_letters) + "".join(rng.choice(rest) for _ in range(rng.randint(3, 14)))
    return {"name": name, "uuid": rand_uuid(rng)}


def rand_arena(rng: random.Random) -> dict:
    """Fixed coordinates would let submitted code recognise a test, so every judging picks its own."""
    return {"x": rng.randint(-20000, 20000), "y": rng.randint(-40, 250), "z": rng.randint(-20000, 20000),
            "radius": ARENA_RADIUS}


def server_settings(rng: random.Random) -> dict[str, str]:
    """server.properties values a submission can read through the API, varied so they identify nothing.

    A normal (not flat) world, like most servers. The world seed is its own value, unrelated to the
    judging seed, which never reaches a game.
    """
    return {
        "level-seed": str(rng.getrandbits(63)),
        "level-type": "minecraft\\:normal",
        "difficulty": rng.choice(["peaceful", "easy", "normal", "hard"]),
        "view-distance": str(rng.randint(4, 6)),
        "simulation-distance": str(rng.randint(4, 6)),
        "max-players": str(rng.randint(5, 60)),
        "spawn-protection": str(rng.choice([0, 16])),
    }


def rand_pos(rng: random.Random, arena: dict) -> list[int]:
    r = arena["radius"]
    return [arena["x"] + rng.randint(-r, r - 1), arena["y"] + rng.randint(0, 30),
            arena["z"] + rng.randint(-r, r - 1)]


def stratified(rng: random.Random, count: int, strata: list[dict]) -> list[dict]:
    if count < len(strata):
        raise ValueError(f"{count} cases cannot cover {len(strata)} required situations")
    plan = [dict(s) for s in strata] + [{} for _ in range(count - len(strata))]
    rng.shuffle(plan)
    return plan


def choose(situation: dict, key: str, neutral, random_value):
    """A required situation keeps every decision it does not name neutral, so nothing random can mask it."""
    if key in situation:
        return situation[key]
    return neutral if situation else random_value()


# ---------------------------------------------------------------------------
# ServerPlayerGameMode#destroyBlock: block, tool, game mode, event decisions
# ---------------------------------------------------------------------------
_BLOCKS = (
    "minecraft:stone", "minecraft:dirt", "minecraft:oak_log", "minecraft:oak_leaves", "minecraft:glass",
    "minecraft:diamond_ore", "minecraft:coal_ore", "minecraft:redstone_ore", "minecraft:iron_ore",
    "minecraft:spawner", "minecraft:chest", "minecraft:obsidian", "minecraft:netherrack",
    "minecraft:bookshelf", "minecraft:melon", "minecraft:wheat",
)
_GAME_MASTER_BLOCKS = ("minecraft:command_block", "minecraft:structure_block", "minecraft:jigsaw")
_ORES = ("minecraft:diamond_ore", "minecraft:coal_ore", "minecraft:redstone_ore", "minecraft:iron_ore")
_TOOLS = (
    "minecraft:air", "minecraft:stick", "minecraft:wooden_pickaxe", "minecraft:iron_pickaxe",
    "minecraft:diamond_pickaxe", "minecraft:netherite_pickaxe", "minecraft:iron_shovel",
    "minecraft:iron_axe", "minecraft:iron_hoe", "minecraft:shears", "minecraft:diamond_sword", TEST_TOOL,
)


def destroy_block(rng: random.Random, count: int, arena: dict) -> list[dict]:
    survival = {"gameType": "survival"}
    strata = [
        {"gameType": "creative", "tool": "minecraft:diamond_sword"},
        {"gameType": "spectator"},
        {"gameType": "spectator", "break": "uncancel"},
        {"gameType": "adventure", "canDestroy": True, "tool": "minecraft:iron_pickaxe"},
        {"gameType": "adventure", "canDestroy": False},
        {"gameType": "adventure", "canDestroy": False, "break": "uncancel"},
        {"block": "GAME_MASTER", "tool": "minecraft:stick", **survival},
        {"block": "GAME_MASTER", "tool": "minecraft:stick", "gameType": "creative"},
        {"block": TEST_BLOCK, "tool": TEST_TOOL, "break": "cancel", **survival},
        {"block": TEST_BLOCK, "tool": TEST_TOOL, "startBreakCancel": True, "break": "none", **survival},
        {"block": TEST_BLOCK, "canHarvest": False, "break": "none", **survival},
        {"block": TEST_BLOCK, "tool": "minecraft:air", "canHarvest": True, "break": "none", **survival},
        {"block": TEST_BLOCK, "destroyedFalse": True, "break": "none", **survival},
        {"block": TEST_BLOCK, "tool": "minecraft:stick", "destroyedFalse": True, "gameType": "creative",
         "break": "none"},
        {"block": "minecraft:stone", "tool": "minecraft:iron_pickaxe", "damageLeft": 1, "break": "none", **survival},
        {"block": TEST_BLOCK, "tool": TEST_TOOL, "damageLeft": 1, "break": "none", **survival},
        {"block": "ORE", "tool": "minecraft:diamond_pickaxe", "break": "setExp", **survival},
        {"block": "ORE", "tool": "minecraft:diamond_pickaxe", "fortune": 3, "break": "none", **survival},
        {"block": "ORE", "tool": "minecraft:diamond_pickaxe", "silk": True, **survival},
        {"block": "minecraft:stone", "tool": "minecraft:iron_pickaxe", "harvestCheck": False, "break": "none",
         **survival},
        {"block": "minecraft:stone", "tool": "minecraft:air", "harvestCheck": True, "break": "none", **survival},
        {"block": "minecraft:chest", "break": "none", **survival},
        {"block": "minecraft:wheat", "break": "none", **survival},
        {"block": "minecraft:spawner", "tool": "minecraft:iron_pickaxe", "break": "none", **survival},
        {"block": TEST_BLOCK, "tool": TEST_TOOL, "canHarvest": True, "break": "none", **survival},
        {"block": TEST_BLOCK, "tool": "minecraft:iron_pickaxe", "canHarvest": True, "break": "setExp", **survival},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        block = s.get("block") or rng.choice(_BLOCKS + (TEST_BLOCK,) * 4)
        if block == "GAME_MASTER":
            block = rng.choice(_GAME_MASTER_BLOCKS)
        elif block == "ORE":
            block = rng.choice(_ORES)
        game = s.get("gameType") or rng.choices(["survival", "creative", "adventure", "spectator"], [6, 2, 1, 1])[0]
        item = s.get("tool") or rng.choice(_TOOLS)
        tool: dict = {"item": item}
        damage_left = choose(s, "damageLeft", None, lambda: rng.randint(1, 3) if rng.random() < 0.15 else None)
        if damage_left is not None:
            tool["damageLeft"] = damage_left
        if item != "minecraft:air":
            tool["fortune"] = choose(s, "fortune", 0, lambda: rng.choice([0, 0, 0, 1, 2, 3]))
            tool["silk"] = choose(s, "silk", False, lambda: rng.random() < 0.15)
            if game == "adventure" and choose(s, "canDestroy", False, lambda: rng.random() < 0.5):
                tool["canDestroy"] = [block]
        action = choose(s, "break", "none",
                        lambda: rng.choices(["none", "cancel", "setExp", "uncancel"], [6, 1, 2, 1])[0])
        event: dict = {"action": action}
        if action == "setExp":
            event["exp"] = rng.choice([1, 3, 7, 11, rng.randint(12, 60)])
        case = {
            "pos": rand_pos(rng, arena),
            "block": block,
            "gameType": game,
            "player": rand_player(rng),
            "tool": tool,
            "breakEvent": event,
            "harvestCheck": choose(s, "harvestCheck", None,
                                   lambda: rng.choices([None, True, False], [8, 1, 1])[0]),
            "hooks": {
                "startBreakCancel": choose(s, "startBreakCancel", False, lambda: rng.random() < 0.1),
                "canHarvest": choose(s, "canHarvest", None,
                                     lambda: rng.choices([None, True, False], [6, 1, 1])[0]),
                "destroyedFalse": choose(s, "destroyedFalse", False, lambda: rng.random() < 0.1),
            },
        }
        if block == "minecraft:chest":
            case["chestItems"] = [
                {"slot": slot, "item": rng.choice(["minecraft:apple", "minecraft:iron_ingot", "minecraft:stick"]),
                 "count": rng.randint(1, 64)}
                for slot in rng.sample(range(27), rng.randint(1, 4))
            ]
        if block == "minecraft:wheat":
            case["age"] = rng.randint(0, 7)
        cases.append(case)
    return cases


# ---------------------------------------------------------------------------
# AbstractFurnaceBlockEntity#serverTick: fuel, counts, NBT, burn times, output slot
# ---------------------------------------------------------------------------
_FURNACE_INPUTS = {
    "furnace": ("minecraft:raw_iron", "minecraft:raw_gold", "minecraft:raw_copper", "minecraft:cobblestone",
                "minecraft:potato", "minecraft:beef", "minecraft:oak_log", "minecraft:wet_sponge",
                "minecraft:cactus", "minecraft:sand", "minecraft:clay_ball", "minecraft:dirt"),
    "blast_furnace": ("minecraft:raw_iron", "minecraft:raw_gold", "minecraft:raw_copper", "minecraft:iron_ore",
                      "minecraft:dirt"),
    "smoker": ("minecraft:beef", "minecraft:potato", "minecraft:kelp", "minecraft:porkchop", "minecraft:dirt"),
}
_SMELT_RESULTS = {
    "minecraft:raw_iron": "minecraft:iron_ingot", "minecraft:raw_gold": "minecraft:gold_ingot",
    "minecraft:raw_copper": "minecraft:copper_ingot", "minecraft:iron_ore": "minecraft:iron_ingot",
    "minecraft:cobblestone": "minecraft:stone", "minecraft:potato": "minecraft:baked_potato",
    "minecraft:beef": "minecraft:cooked_beef", "minecraft:porkchop": "minecraft:cooked_porkchop",
    "minecraft:oak_log": "minecraft:charcoal", "minecraft:wet_sponge": "minecraft:sponge",
    "minecraft:cactus": "minecraft:green_dye", "minecraft:sand": "minecraft:glass",
    "minecraft:clay_ball": "minecraft:brick", "minecraft:kelp": "minecraft:dried_kelp",
}
_FUELS = (
    "minecraft:coal", "minecraft:charcoal", "minecraft:stick", "minecraft:oak_planks", "minecraft:lava_bucket",
    "minecraft:blaze_rod", "minecraft:dried_kelp_block", "minecraft:bamboo", "minecraft:feather",
    "minecraft:bucket", TEST_FUEL,
)
_FUEL_MAX = {"minecraft:lava_bucket": 1, "minecraft:bucket": 16}


def furnace_tick(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"kind": kind, "fuel": TEST_FUEL, "fuelCount": n, "event": "none", "lit": False, "output": "empty",
         "input": "minecraft:beef" if kind == "smoker" else "minecraft:raw_iron"}
        for kind in _FURNACE_INPUTS for n in (1, "many")
    ]
    strata += [
        {"kind": "furnace", "fuel": "minecraft:lava_bucket", "lit": False, "output": "empty", "event": "none",
         "input": "minecraft:raw_iron"},
        {"kind": "blast_furnace", "fuel": "minecraft:coal", "lit": False, "output": "empty", "event": "none",
         "input": "minecraft:raw_iron"},
        {"kind": "smoker", "fuel": "minecraft:coal", "lit": False, "output": "empty", "event": "none",
         "input": "minecraft:beef"},
        {"kind": "furnace", "fuel": "minecraft:coal", "event": "cancel", "lit": False, "output": "empty",
         "input": "minecraft:raw_iron"},
        {"kind": "furnace", "fuel": "minecraft:coal", "event": "zero", "lit": False, "output": "empty",
         "input": "minecraft:raw_iron"},
        {"kind": "furnace", "fuel": "minecraft:feather", "event": "set", "lit": False, "output": "empty",
         "input": "minecraft:raw_iron"},
        {"event": "set", "lit": False, "output": "empty", "kind": "furnace", "input": "minecraft:raw_iron"},
        {"kind": "furnace", "input": "minecraft:wet_sponge", "fuel": "minecraft:bucket", "lit": True,
         "cook": "last", "output": "empty"},
        {"kind": "furnace", "input": "minecraft:raw_iron", "output": "nearFull", "cook": "last", "lit": True},
        {"kind": "furnace", "input": "minecraft:raw_iron", "fuel": "minecraft:coal", "output": "full",
         "cook": "last", "lit": False, "event": "none"},
        {"kind": "furnace", "input": "minecraft:raw_iron", "fuel": "minecraft:coal", "output": "other",
         "cook": "last", "lit": False, "event": "none"},
        {"input": "minecraft:dirt", "kind": "furnace", "fuel": "minecraft:coal", "lit": False, "event": "none"},
        {"kind": "furnace", "input": "minecraft:raw_iron", "fuel": "minecraft:coal", "cook": "last", "lit": False,
         "output": "empty", "event": "none"},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        kind = s.get("kind") or rng.choice(tuple(_FURNACE_INPUTS))
        source = s.get("input") or rng.choice(_FURNACE_INPUTS[kind])
        fuel = s.get("fuel") or rng.choice(_FUELS)
        max_count = _FUEL_MAX.get(fuel, 64)
        wanted = s.get("fuelCount")
        if wanted == "many":
            fuel_count = rng.randint(2, max_count) if max_count > 1 else 1
        elif wanted:
            fuel_count = wanted
        else:
            fuel_count = min(max_count, rng.choice([1, 1, 2, rng.randint(1, 64)]))
        fuel_stack: dict = {"item": fuel, "count": fuel_count}
        if fuel == TEST_FUEL:
            fuel_stack["remTag"] = rand_word(rng)
        result = _SMELT_RESULTS.get(source)
        mode = s.get("output") or rng.choices(["empty", "partial", "nearFull", "full", "other"], [5, 1, 1, 1, 1])[0]
        output = None
        if mode == "other" or (result is None and mode != "empty"):
            output = {"item": "minecraft:stick", "count": rng.randint(1, 64)}
        elif mode == "partial":
            output = {"item": result, "count": rng.randint(1, 61)}
        elif mode == "nearFull":
            output = {"item": result, "count": rng.choice([62, 63])}
        elif mode == "full":
            output = {"item": result, "count": 64}
        lit = choose(s, "lit", False, lambda: rng.random() < 0.25)
        action = choose(s, "event", "none", lambda: rng.choices(["none", "set", "zero", "cancel"], [6, 2, 1, 1])[0])
        event: dict = {"action": action}
        if action == "set":
            event["value"] = rng.randint(1, 3000)
        cases.append({
            "pos": rand_pos(rng, arena),
            "kind": kind,
            "input": {"item": source, "count": rng.randint(1, 4)},
            "fuel": fuel_stack,
            "output": output,
            "litTime": rng.randint(1, 200) if lit else 0,
            "cook": s.get("cook") or rng.choices(["zero", "last", "mid"], [3, 3, 1])[0],
            "fuelEvent": event,
            "ticks": rng.randint(1, 3),
        })
    return cases


# ---------------------------------------------------------------------------
# TagLoader#load: pack order, values / remove / replace, optional and tag entries
# ---------------------------------------------------------------------------
def tag_load(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [{"readd": True}, {"replaceLater": True}, {"removeTagRef": True}, {"removeMissing": True},
              {"optionalMissing": True}]
    cases = []
    for s in stratified(rng, count, strata):
        namespace = rand_word(rng, 6, 12)
        elements = [f"{namespace}:{rand_word(rng)}{i}" for i in range(rng.randint(4, 10))]
        # Ids whose path starts with this prefix do not exist; the prefix itself is random per case.
        missing_prefix = rand_word(rng, 6, 10) + "_"
        missing = [f"{namespace}:{missing_prefix}{rand_word(rng)}" for _ in range(3)]
        tag_count = rng.randint(2 if s.get("removeTagRef") else 1, 4)
        tags = [f"{rand_word(rng)}_{i}" for i in range(tag_count)]
        pack_count = rng.randint(3 if s.get("readd") or s.get("replaceLater") else 1, 4)

        def entry(index: int, removal: bool):
            kinds = ["element"] * 6 + ["optionalElement"]
            if index > 0:
                kinds += ["tag", "tag", "optionalTag"]
            kind = rng.choice(kinds)
            if kind == "element":
                # A required missing value would only exercise vanilla's error path, so missing ids
                # are used where Forge changes behaviour: removals and optional entries.
                return rng.choice(elements + missing if removal else elements)
            if kind == "optionalElement":
                return {"id": rng.choice(elements + missing), "required": False}
            if kind == "tag":
                # Only lower indices: no cycles, and every tag is defined in at least one pack.
                return f"#{namespace}:{tags[rng.randrange(index)]}"
            target = rng.choice(tags[:index] + [missing_prefix + rand_word(rng)])
            return {"id": f"#{namespace}:{target}", "required": False}

        def tag_file(index: int) -> dict:
            body: dict = {"values": [entry(index, False) for _ in range(rng.randint(0, 4))]}
            removals = [entry(index, True) for _ in range(rng.choice([0, 0, 1, 2, 3]))]
            if removals:
                body["remove"] = removals
            if rng.random() < 0.12:
                body["replace"] = True
            return body

        packs = [{"id": f"{rand_word(rng)}_{p}", "files": {}} for p in range(pack_count)]
        for pack in packs:
            for index, tag in enumerate(tags):
                if rng.random() < 0.65:
                    pack["files"][tag] = tag_file(index)
        for index, tag in enumerate(tags):
            if not any(tag in pack["files"] for pack in packs):
                rng.choice(packs)["files"][tag] = tag_file(index)

        def file_of(pack_index: int, tag: str) -> dict:
            return packs[pack_index]["files"].setdefault(tag, {"values": []})

        if s.get("readd"):
            element = rng.choice(elements)
            file_of(0, tags[0])["values"].append(element)
            file_of(1, tags[0]).setdefault("remove", []).append(element)
            file_of(2, tags[0])["values"].append(element)
            file_of(2, tags[0]).pop("replace", None)
            file_of(1, tags[0]).pop("replace", None)
        if s.get("replaceLater"):
            file_of(2, tags[0])["replace"] = True
        if s.get("removeTagRef"):
            shared = rng.sample(elements, 2)
            file_of(0, tags[0])["values"].extend(shared)
            file_of(0, tags[1])["values"].extend(shared + [rng.choice(elements)])
            file_of(pack_count - 1, tags[1]).setdefault("remove", []).append(f"#{namespace}:{tags[0]}")
        if s.get("removeMissing"):
            file_of(pack_count - 1, tags[0]).setdefault("remove", []).append(rng.choice(missing))
        if s.get("optionalMissing"):
            file_of(0, tags[0])["values"].append({"id": rng.choice(missing), "required": False})
        cases.append({"namespace": namespace, "directory": "tags/" + rand_word(rng, 4, 10), "packs": packs,
                      "missingPrefix": missing_prefix})
    return cases


# ---------------------------------------------------------------------------
# ItemStack#getAttributeModifiers: item, NBT modifiers, event edits
# ---------------------------------------------------------------------------
_ATTR_ITEMS = (
    "minecraft:iron_sword", "minecraft:diamond_axe", "minecraft:netherite_pickaxe", "minecraft:trident",
    "minecraft:leather_boots", "minecraft:diamond_chestplate", "minecraft:turtle_helmet",
    "minecraft:netherite_leggings", "minecraft:stick", TEST_ATTR_TOOL,
)


def _modifier(rng: random.Random) -> dict:
    return {
        "attribute": rng.choice(ATTRIBUTES),
        "amount": round(rng.uniform(-10.0, 10.0), 2),
        "operation": rng.randint(0, 2),
        "uuid": rand_uuid(rng),
        "name": rand_word(rng),
    }


def attr_modifiers(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"item": TEST_ATTR_TOOL, "boost": True, "eventOps": ["add"], "nbt": False},
        {"item": TEST_ATTR_TOOL, "boost": False, "eventOps": [], "nbt": False},
        {"item": "minecraft:iron_sword", "eventOps": ["removeAttribute"], "nbt": False},
        {"item": "minecraft:diamond_chestplate", "eventOps": ["clear", "add"], "nbt": False},
        {"item": "minecraft:diamond_axe", "eventOps": ["removeModifier"], "nbt": False},
        {"item": "minecraft:stick", "eventOps": ["add", "add"], "nbt": True},
        {"item": "minecraft:netherite_pickaxe", "eventOps": [], "nbt": True, "zeroUuid": True},
        {"item": "minecraft:leather_boots", "eventOps": ["add"], "nbt": True, "bogus": True},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        item = s.get("item") or rng.choice(_ATTR_ITEMS)
        nbt = None
        has_nbt = s["nbt"] if "nbt" in s else rng.random() < 0.4
        if has_nbt:
            nbt = []
            for _ in range(rng.randint(1, 3)):
                entry = _modifier(rng)
                entry["slot"] = rng.choice((None, None) + SLOTS)
                nbt.append(entry)
            if s.get("zeroUuid") or rng.random() < 0.1:
                zero = _modifier(rng)
                zero.update(uuid="00000000-0000-0000-0000-000000000000", slot=None)
                nbt.append(zero)
            if s.get("bogus") or rng.random() < 0.1:
                bogus = _modifier(rng)
                bogus.update(attribute=rand_word(rng) + ":" + rand_word(rng), slot=None)
                nbt.append(bogus)
        kinds = s.get("eventOps")
        if kinds is None:
            kinds = [rng.choice(["add", "removeAttribute", "removeModifier", "clear"])
                     for _ in range(rng.choice([0, 1, 1, 2]))]
        ops = []
        for kind in kinds:
            if kind == "add":
                ops.append({"type": "add", **_modifier(rng)})
            elif kind == "removeAttribute":
                ops.append({"type": "removeAttribute", "attribute": rng.choice(ATTRIBUTES[:4])})
            elif kind == "removeModifier":
                ops.append({"type": "removeModifier", "index": rng.randrange(16)})
            else:
                ops.append({"type": "clear"})
        cases.append({
            "item": item,
            "boost": s["boost"] if "boost" in s else rng.random() < 0.5,
            "markerKey": rand_word(rng),
            "marker": rand_word(rng),
            "nbtModifiers": nbt,
            # null slot: the listener edits every slot query of this stack (required situations do that).
            "event": {"slot": None if "item" in s else rng.choice((None,) + SLOTS), "ops": ops},
        })
    return cases


# ---------------------------------------------------------------------------
# LootTable#addPool: operation order, pool names, frozen state
# ---------------------------------------------------------------------------
_LOOT_ITEMS = ("minecraft:coal", "minecraft:diamond", "minecraft:stick", "minecraft:feather",
               "minecraft:iron_ingot", "minecraft:apple", "minecraft:bone", "minecraft:string")


def loot_pools(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [{"dupName": True}, {"sameInstance": True}, {"removeMissing": True}, {"removeExisting": True},
              {"freeze": "add"}, {"freeze": "remove"}, {"unnamedThenAdd": True}, {"getMissing": True}]
    cases = []
    for s in stratified(rng, count, strata):
        names = [rand_word(rng) for _ in range(5)]

        def add(name):
            return {"op": "add", "name": name, "item": rng.choice(_LOOT_ITEMS), "count": rng.randint(1, 3)}

        ops = [add(name) for name in rng.sample(names, rng.randint(0, 3))]
        for _ in range(rng.randint(2, 7)):
            kind = rng.choices(["add", "addExisting", "remove", "get", "roll"], [4, 1, 2, 2, 1])[0]
            if kind == "add":
                ops.append(add(rng.choice(names + [None])))
            elif kind == "addExisting":
                ops.append({"op": "addExisting", "index": rng.randrange(8)})
            elif kind == "roll":
                ops.append({"op": "roll"})
            else:
                ops.append({"op": kind, "name": rng.choice(names)})
        if s.get("dupName"):
            ops += [add(names[0]), add(names[0])]
        if s.get("sameInstance"):
            # Unnamed, so only the same-instance rule can reject the second add.
            ops += [add(None), {"op": "addExisting", "index": -1}]
        if s.get("removeMissing"):
            ops.append({"op": "remove", "name": "absent_" + rand_word(rng)})
        if s.get("removeExisting"):
            ops += [add(names[2]), {"op": "remove", "name": names[2]}, {"op": "get", "name": names[2]}]
        if s.get("unnamedThenAdd"):
            ops += [add(None), add(names[3]), add(None)]
        if s.get("getMissing"):
            ops.append({"op": "get", "name": "absent_" + rand_word(rng)})
        if s.get("freeze") or rng.random() < 0.15:
            ops.append({"op": "freeze"})
            after = s.get("freeze") or rng.choice(["add", "remove"])
            ops.append(add(names[4]) if after == "add" else {"op": "remove", "name": names[0]})
        ops.append({"op": "roll"})
        cases.append({"ops": ops, "rollSeed": rng.getrandbits(48)})
    return cases


GENERATORS = {
    "destroy_block": destroy_block,
    "furnace_tick": furnace_tick,
    "tag_load": tag_load,
    "attr_modifiers": attr_modifiers,
    "loot_pools": loot_pools,
}
# Generators whose cases act at block positions, inside their scenario's arena.
POSITIONAL = frozenset({"destroy_block", "furnace_tick"})
