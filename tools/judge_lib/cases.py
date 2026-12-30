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
        {"block": "GAME_MASTER", "tool": "minecraft:stick", "gameType": "creative", "op": True},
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
            "op": choose(s, "op", False, lambda: rng.random() < 0.1 if game == "creative" else False),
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
_FUEL_MAX = {"minecraft:lava_bucket": 1, "minecraft:bucket": 16, "minecraft:air": 1}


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
        {"kind": "furnace", "input": "minecraft:wet_sponge", "fuel": "minecraft:air", "lit": True,
         "cook": "last", "output": "empty", "event": "none"},
        {"kind": "furnace", "input": "minecraft:wet_sponge", "fuel": "minecraft:coal", "lit": True,
         "cook": "last", "output": "empty", "event": "none"},
        {"kind": "furnace", "input": "minecraft:raw_iron", "output": "nearFull", "cook": "last", "lit": True},
        {"kind": "furnace", "input": "minecraft:raw_iron", "fuel": "minecraft:coal", "output": "full",
         "cook": "last", "lit": False, "event": "none"},
        {"kind": "furnace", "input": "minecraft:raw_iron", "fuel": "minecraft:coal", "output": "other",
         "cook": "last", "lit": False, "event": "none"},
        {"input": "minecraft:dirt", "kind": "furnace", "fuel": "minecraft:coal", "lit": False, "event": "none"},
        {"kind": "furnace", "input": "minecraft:raw_iron", "fuel": "minecraft:coal", "cook": "last", "lit": False,
         "output": "empty", "event": "none"},
        {"kind": "furnace", "input": "minecraft:air", "inputCount": 1, "fuel": "minecraft:coal", "cook": "zero",
         "lit": True, "output": "empty", "event": "none"},
        # Task 27: smelting recipe whose assembled result is empty (air).
        {"kind": "furnace", "input": "rotcennoc_testmod:test_t27_empty_input", "inputCount": 1,
         "fuel": "minecraft:coal", "fuelCount": 1, "lit": False, "output": "empty", "cook": "zero",
         "event": "none", "ticks": 2},
        # Task 27: output maxStackSize 16 < result maxStackSize 32 with combined count 17 <= maxStackSize 64.
        {"kind": "furnace", "input": "rotcennoc_testmod:test_t27_stack_input", "inputCount": 1,
         "fuel": "minecraft:coal", "fuelCount": 1, "lit": True, "output": "t27SmallMax", "cook": "mid",
         "event": "none", "ticks": 2},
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
        if mode == "t27SmallMax":
            output = {"item": "rotcennoc_testmod:test_t27_stack_item", "count": 16}
        elif mode == "other" or (result is None and mode != "empty"):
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
            "input": {"item": source, "count": s.get("inputCount") or rng.randint(1, 4)},
            "fuel": fuel_stack,
            "output": output,
            "litTime": rng.randint(1, 200) if lit else 0,
            "cook": s.get("cook") or rng.choices(["zero", "last", "mid"], [3, 3, 1])[0],
            "fuelEvent": event,
            "ticks": s["ticks"] if "ticks" in s else rng.randint(1, 3),
        })
    return cases


# ---------------------------------------------------------------------------
# TagLoader#load: pack order, values / remove / replace, optional and tag entries
# ---------------------------------------------------------------------------
def tag_load(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [{"readd": True}, {"replaceLater": True}, {"removeTagRef": True}, {"removeMissing": True},
              {"optionalMissing": True}, {"requiredMissingWithRemove": True}]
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
        if s.get("requiredMissingWithRemove"):
            for pack in packs:
                if tags[0] in pack["files"]:
                    pack["files"][tags[0]].pop("replace", None)
            file_of(0, tags[0])["values"].append(rng.choice(missing))
            file_of(pack_count - 1, tags[0]).setdefault("remove", []).append(rng.choice(elements))
        cases.append({"namespace": namespace, "directory": "tags/" + rand_word(rng, 4, 10), "packs": packs,
                      "missingPrefix": missing_prefix,
                      "directBuild": bool(s.get("requiredMissingWithRemove"))})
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
        {"item": "minecraft:stick", "eventOps": ["add"], "nbt": False, "boost": False, "noTag": True},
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
        boost = s["boost"] if "boost" in s else rng.random() < 0.5
        if "noTag" in s:
            no_tag = bool(s["noTag"])
        else:
            no_tag = (not has_nbt) and (not boost) and rng.random() < 0.25
        cases.append({
            "item": item,
            "boost": False if no_tag else boost,
            "noTag": no_tag,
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


# ---------------------------------------------------------------------------
# Task 17: the remaining 23 task-11 conflict methods
# ---------------------------------------------------------------------------
def _loot_pool(rng: random.Random, name) -> dict:
    return {"name": name, "item": rng.choice(_LOOT_ITEMS), "count": rng.randint(1, 3), "rolls": rng.randint(1, 2)}


def _loot_op_pool(rng: random.Random, name) -> dict:
    return {"name": name, "item": rng.choice(_LOOT_ITEMS), "count": rng.randint(1, 3)}


def loot_ctor(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"built": 0, "ops": ["add"]},
        {"built": 1, "ops": ["add"]},
        {"built": 2, "ops": ["add", "get", "roll"]},
        {"built": 1, "ops": ["add", "addExisting"]},
        {"built": 0, "ops": ["add", "remove", "roll"]},
        {"built": 3, "ops": ["get", "roll"]},
        {"built": 2, "ops": ["remove", "add", "roll"]},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            s = {"built": rng.randint(0, 3), "ops": [rng.choice(["add", "add", "remove", "get", "roll", "addExisting"])
                                                 for _ in range(rng.randint(1, 4))]}
        names = [rand_word(rng) for _ in range(9)]
        built = [_loot_pool(rng, names[i] if rng.random() < 0.7 else None) for i in range(s["built"])]
        ops = []
        for kind in s["ops"]:
            if kind == "add":
                ops.append({"op": "add", **_loot_op_pool(rng, names[4 + rng.randrange(5)])})
            elif kind == "addExisting":
                ops.append({"op": "addExisting", "index": rng.randrange(8)})
            elif kind in ("remove", "get"):
                ops.append({"op": kind, "name": rng.choice(names[:s["built"]] + [names[4]])})
            else:
                ops.append({"op": "roll"})
        cases.append({"built": built, "ops": ops, "rollSeed": rng.getrandbits(48)})
    return cases


def loot_freeze(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"pools": 0, "post": "none"},
        {"pools": 1, "post": "add"},
        {"pools": 2, "post": "remove"},
        {"pools": 3, "post": "add"},
        {"pools": 1, "post": "none", "twice": True},
        {"pools": 2, "post": "remove", "twice": True},
        {"pools": 0, "post": "add"},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            s = {"pools": rng.randint(0, 3), "post": rng.choice(["none", "add", "remove"]),
                 "twice": rng.random() < 0.2}
        names = [rand_word(rng) for _ in range(9)]
        pools = [_loot_pool(rng, names[i] if rng.random() < 0.75 else None) for i in range(s["pools"])]
        post_name = rng.choice(names[:max(1, s["pools"])] + [names[4]])
        cases.append({"pools": pools, "post": s["post"], "postName": post_name,
                      "postItem": rng.choice(_LOOT_ITEMS), "postCount": rng.randint(1, 3),
                      "twice": bool(s.get("twice")), "rollSeed": rng.getrandbits(48)})
    return cases


def loot_get_pool(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"named": 1, "unnamed": 0, "mode": "existing"},
        {"named": 1, "unnamed": 0, "mode": "missing"},
        {"named": 2, "unnamed": 0, "mode": "all"},
        {"named": 3, "unnamed": 0, "mode": "random"},
        {"named": 1, "unnamed": 1, "mode": "all"},
        {"named": 2, "unnamed": 0, "mode": "afterRemove"},
        {"named": 1, "unnamed": 0, "mode": "afterAdd"},
        {"named": 1, "unnamed": 1, "mode": "random"},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            s = {"named": rng.randint(1, 3), "unnamed": rng.randint(0, 1),
                 "mode": rng.choice(["existing", "missing", "all", "random", "afterRemove", "afterAdd"])}
        names = [rand_word(rng) for _ in range(9)]
        named = [names[i] for i in range(s["named"])]
        pools = [_loot_pool(rng, names[i]) for i in range(s["named"])]
        pools += [_loot_pool(rng, None) for _ in range(s["unnamed"])]
        rng.shuffle(pools)
        missing = ["absent_" + rand_word(rng) for _ in range(2)]
        remove_name = None
        add_pool = None
        mode = s["mode"]
        if mode == "existing":
            queries = [rng.choice(named)]
        elif mode == "missing":
            queries = [rng.choice(missing)]
        elif mode == "all":
            queries = named[:]
            rng.shuffle(queries)
        elif mode == "random":
            queries = named[:] + missing[:1]
            rng.shuffle(queries)
        elif mode == "afterRemove":
            remove_name = named[0]
            queries = [remove_name, rng.choice(missing)]
        else:
            add_pool = _loot_pool(rng, names[5])
            queries = [names[5], rng.choice(missing)]
        cases.append({"pools": pools, "queries": queries, "removeName": remove_name, "addPool": add_pool})
    return cases


def loot_random_items(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [{"pools": 0}, {"pools": 1, "uniform": False, "multi": False},
              {"pools": 1, "uniform": True, "multi": False}, {"pools": 1, "uniform": False, "multi": True},
              {"pools": 2, "uniform": False, "multi": True}, {"pools": 2, "uniform": True, "multi": False},
              {"pools": 3, "uniform": False, "multi": False}, {"pools": 3, "uniform": True, "multi": True}]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            s = {"pools": rng.randint(0, 3), "uniform": rng.random() < 0.5, "multi": rng.random() < 0.5}
        pools = []
        for _ in range(s["pools"]):
            if s.get("uniform") and rng.random() < 0.6:
                lo = rng.randint(0, 2)
                rolls = {"type": "uniform", "min": lo, "max": lo + rng.randint(1, 3)}
            else:
                rolls = {"type": "const", "value": rng.randint(0, 4)}
            entries = [{"item": rng.choice(_LOOT_ITEMS), "count": rng.randint(1, 5)}
                       for _ in range(rng.randint(2, 3) if s.get("multi") else 1)]
            pools.append({"rolls": rolls, "entries": entries})
        cases.append({"pools": pools, "rollSeed": rng.getrandbits(48)})
    return cases


def loot_validate(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"pools": 1, "items": 1, "refs": 0, "existing": False},
        {"pools": 1, "items": 0, "refs": 1, "existing": False},
        {"pools": 1, "items": 1, "refs": 2, "existing": False},
        {"pools": 1, "items": 1, "refs": 1, "existing": True},
        {"pools": 0, "items": 0, "refs": 0, "existing": False},
        {"pools": 2, "items": 2, "refs": 1, "existing": False},
        {"pools": 1, "items": 0, "refs": 2, "existing": True},
        {"pools": 2, "items": 1, "refs": 0, "existing": False},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            s = {"pools": rng.randint(0, 2), "items": rng.randint(0, 2), "refs": rng.randint(0, 2),
                 "existing": rng.random() < 0.3}
        pools = []
        for _ in range(s["pools"]):
            entries = [{"kind": "item", "item": rng.choice(_LOOT_ITEMS), "count": rng.randint(1, 3)}
                       for _ in range(s["items"])]
            for _ in range(s["refs"]):
                rid = "minecraft:blocks/dirt" if s["existing"] else f"mod{rand_word(rng)}:{rand_word(rng)}"
                entries.append({"kind": "ref", "id": rid})
            if not entries:
                entries.append({"kind": "item", "item": rng.choice(_LOOT_ITEMS), "count": 1})
            rng.shuffle(entries)
            pools.append({"rolls": rng.randint(1, 2), "entries": entries})
        cases.append({"pools": pools})
    return cases


def loot_remove_pool(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"pools": 1, "ops": ["removeExisting", "get"]},
        {"pools": 1, "ops": ["removeMissing", "get"]},
        {"pools": 2, "ops": ["removeExisting", "removeExisting"]},
        {"pools": 3, "ops": ["removeMiddle", "roll"]},
        {"pools": 1, "ops": ["freeze", "removeExisting"]},
        {"pools": 1, "ops": ["removeExisting", "addSame", "get"]},
        {"pools": 2, "ops": ["roll", "removeExisting", "roll"]},
        {"pools": 2, "ops": ["removeExisting", "get", "roll"]},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            s = {"pools": rng.randint(1, 3), "ops": [rng.choice(["removeExisting", "removeMissing", "get", "freeze", "addSame", "roll"])
                                                     for _ in range(rng.randint(1, 4))]}
        names = [rand_word(rng) for _ in range(6)]
        pools = [_loot_pool(rng, names[i]) for i in range(s["pools"])]
        ops = []
        for kind in s["ops"]:
            if kind == "removeExisting":
                ops.append({"op": "remove", "name": rng.choice(names[:s["pools"]])})
            elif kind == "removeMiddle":
                ops.append({"op": "remove", "name": names[1]})
            elif kind == "removeMissing":
                ops.append({"op": "remove", "name": "absent_" + rand_word(rng)})
            elif kind == "get":
                ops.append({"op": "get", "name": rng.choice(names[:s["pools"]] + ["absent_" + rand_word(rng)])})
            elif kind == "freeze":
                ops.append({"op": "freeze"})
            elif kind == "addSame":
                ops.append({"op": "add", **_loot_op_pool(rng, names[0])})
            else:
                ops.append({"op": "roll"})
        cases.append({"pools": pools, "ops": ops, "rollSeed": rng.getrandbits(48)})
    return cases


def loot_serializer(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"pools": 0, "named": True, "multi": False},
        {"pools": 1, "named": True, "multi": False},
        {"pools": 1, "named": False, "multi": False},
        {"pools": 2, "named": True, "multi": False},
        {"pools": 3, "named": True, "multi": True},
        {"pools": 2, "named": False, "multi": True},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            s = {"pools": rng.randint(0, 3), "named": rng.random() < 0.6, "multi": rng.random() < 0.4}
        names = [rand_word(rng) for _ in range(6)]
        pools = []
        for i in range(s["pools"]):
            pool = _loot_pool(rng, names[i] if s["named"] else None)
            pool["entries"] = [{"item": rng.choice(_LOOT_ITEMS), "count": rng.randint(1, 4)}
                               for _ in range(rng.randint(2, 3) if s["multi"] else 1)]
            pools.append(pool)
        cases.append({"pools": pools})
    return cases


def registry_codecs(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [{"entries": 0}, {"entries": 1}, {"entries": 2}, {"entries": 3}, {"entries": 5}, {"entries": 6}]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            s = {"entries": rng.randint(0, 6)}
        entries = {}
        while len(entries) < s["entries"]:
            entries[f"{rand_word(rng)}:{rand_word(rng)}"] = rng.randint(-100000, 100000)
        cases.append({"path": rand_word(rng), "entries": entries})
    return cases


def _tag_entry_spec(rng: random.Random):
    kind = rng.choices(["item", "tag", "opt_item", "opt_tag"], [5, 2, 1, 1])[0]
    rid = f"{rand_word(rng)}:{rand_word(rng)}"
    if kind == "item":
        return rid
    if kind == "tag":
        return "#" + rid
    return {"id": ("#" if kind == "opt_tag" else "") + rid, "required": False}


def tagfile_remove(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"remove": "present", "replace": None},
        {"remove": "present", "replace": False},
        {"remove": "present", "replace": True},
        {"remove": "absent", "replace": None},
        {"remove": "absent", "replace": True},
        {"remove": "empty", "replace": False},
        {"remove": "present", "replace": False, "ctor3": True},
        {"remove": "absent", "replace": False, "ctor3": True},
        {"remove": "present", "replace": True, "ctor3": True},
        {"remove": "empty", "replace": True, "ctor3": True},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            s = {"remove": rng.choice(["present", "absent", "empty"]), "replace": rng.choice([None, True, False])}
        values = [_tag_entry_spec(rng) for _ in range(rng.randint(0, 4))]
        if s["remove"] == "present":
            remove = [_tag_entry_spec(rng) for _ in range(rng.randint(1, 3))]
        elif s["remove"] == "empty":
            remove = []
        else:
            remove = None
        ctor3 = None
        if s.get("ctor3") or rng.random() < 0.25:
            ctor3 = {"values": [_tag_entry_spec(rng) for _ in range(rng.randint(0, 3))],
                     "replace": rng.random() < 0.5,
                     "remove": [_tag_entry_spec(rng) for _ in range(rng.randint(0, 3))]}
        cases.append({"values": values, "replace": s["replace"], "remove": remove, "ctor3": ctor3,
                      "ctor2": {"values": [_tag_entry_spec(rng) for _ in range(rng.randint(0, 3))],
                                "replace": rng.random() < 0.5}})
    return cases


def furnace_is_fuel(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"item": TEST_FUEL, "event": "none"},
        {"item": "minecraft:coal", "event": "none"},
        {"item": "minecraft:coal", "event": "zero"},
        {"item": "minecraft:feather", "event": "set"},
        {"item": "minecraft:feather", "event": "cancel"},
        {"item": "minecraft:lava_bucket", "event": "none"},
        {"item": "minecraft:stick", "event": "none"},
        {"item": "minecraft:air", "event": "none"},
        {"item": TEST_FUEL, "event": "zero"},
        {"item": TEST_FUEL, "event": "cancel"},
        {"item": "minecraft:lava_bucket", "event": "zero"},
        {"item": "minecraft:bucket", "event": "none"},
    ]
    fuels = ("minecraft:coal", "minecraft:charcoal", "minecraft:stick", "minecraft:oak_planks",
             "minecraft:lava_bucket", "minecraft:blaze_rod", "minecraft:dried_kelp_block", "minecraft:bamboo",
             "minecraft:feather", "minecraft:bucket", "minecraft:dirt", TEST_FUEL)
    cases = []
    for s in stratified(rng, count, strata):
        item = s.get("item") or rng.choice(fuels)
        action = s.get("event") or rng.choices(["none", "set", "zero", "cancel"], [6, 2, 1, 1])[0]
        event = {"action": action}
        if action == "set":
            event["value"] = rng.randint(1, 3000)
        case = {"item": item, "count": 1 if item == "minecraft:air" else rng.randint(1, 3), "event": event}
        if item == TEST_FUEL:
            case["remTag"] = rand_word(rng)
        cases.append(case)
    return cases


def furnace_burn_duration(rng: random.Random, count: int, arena: dict) -> list[dict]:
    kinds = ("furnace", "blast_furnace", "smoker")
    strata = []
    for kind in kinds:
        food = "minecraft:beef" if kind == "smoker" else "minecraft:raw_iron"
        strata += [
            {"kind": kind, "input": food, "fuel": TEST_FUEL, "fuelCount": 1, "event": "none", "lit": False},
            {"kind": kind, "input": food, "fuel": TEST_FUEL, "fuelCount": "many", "event": "none", "lit": False},
            {"kind": kind, "input": food, "fuel": "minecraft:coal", "fuelCount": 1, "event": "none", "lit": False},
            {"kind": kind, "input": food, "fuel": "minecraft:feather", "fuelCount": 1, "event": "set", "lit": False},
            {"kind": kind, "input": food, "fuel": "minecraft:coal", "fuelCount": 1, "event": "zero", "lit": False},
            {"kind": kind, "input": food, "fuel": "minecraft:coal", "fuelCount": 1, "event": "cancel", "lit": False},
            {"kind": kind, "input": food, "fuel": "minecraft:lava_bucket", "fuelCount": 1, "event": "none", "lit": False},
            {"kind": kind, "input": food, "fuel": "minecraft:dirt", "fuelCount": 1, "event": "none", "lit": False},
            {"kind": kind, "input": food, "fuel": TEST_FUEL, "fuelCount": 1, "event": "none", "lit": True},
            {"kind": kind, "input": "minecraft:dirt", "fuel": TEST_FUEL, "fuelCount": 1, "event": "none", "lit": False},
        ]
    foods = {"furnace": ("minecraft:raw_iron", "minecraft:cobblestone", "minecraft:potato", "minecraft:beef"),
             "blast_furnace": ("minecraft:raw_iron", "minecraft:raw_gold", "minecraft:iron_ore"),
             "smoker": ("minecraft:beef", "minecraft:porkchop", "minecraft:potato", "minecraft:kelp")}
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            kind = rng.choice(kinds)
            s = {"kind": kind, "input": rng.choice(foods[kind]),
                 "fuel": rng.choice([TEST_FUEL, "minecraft:coal", "minecraft:feather", "minecraft:lava_bucket", "minecraft:dirt"]),
                 "fuelCount": rng.choice([1, "many"]), "event": rng.choice(["none", "set", "zero", "cancel"]),
                 "lit": rng.random() < 0.15}
        source = s["input"]
        if source != "minecraft:dirt" and rng.random() < 0.3:
            source = rng.choice(foods[s["kind"]])
        fuel = s["fuel"]
        fuel_count = rng.randint(2, 8) if s["fuelCount"] == "many" else 1
        fuel_stack = {"item": fuel, "count": fuel_count}
        if fuel == TEST_FUEL:
            fuel_stack["remTag"] = rand_word(rng)
        event = {"action": s["event"]}
        if s["event"] == "set":
            event["value"] = rng.randint(1, 3000)
        cases.append({
            "pos": rand_pos(rng, arena),
            "kind": s["kind"],
            "input": {"item": source, "count": rng.randint(1, 4)},
            "fuel": fuel_stack,
            "litTime": rng.randint(1, 200) if s["lit"] else 0,
            "fuelEvent": event,
            "ticks": rng.randint(1, 2),
        })
    return cases


def brewing_brew(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"ingredient": TEST_FUEL, "ingCount": 1, "cancel": False, "brewTime": 1, "bottles": "glass", "fuel": 1},
        {"ingredient": TEST_FUEL, "ingCount": 2, "cancel": False, "brewTime": 1, "bottles": "glass", "fuel": 20},
        {"ingredient": TEST_FUEL, "ingCount": 1, "cancel": True, "brewTime": 1, "bottles": "glass", "fuel": 1},
        {"ingredient": TEST_FUEL, "ingCount": 2, "cancel": True, "brewTime": 1, "bottles": "glass", "fuel": 20},
        {"ingredient": "minecraft:nether_wart", "ingCount": 1, "cancel": False, "brewTime": 1, "bottles": "water", "fuel": 20},
        {"ingredient": "minecraft:nether_wart", "ingCount": 2, "cancel": False, "brewTime": 1, "bottles": "water", "fuel": 1},
        {"ingredient": "minecraft:sugar", "ingCount": 1, "cancel": False, "brewTime": 1, "bottles": "awkward", "fuel": 20},
        {"ingredient": "minecraft:glowstone_dust", "ingCount": 1, "cancel": False, "brewTime": 1, "bottles": "awkward", "fuel": 20},
        {"ingredient": "minecraft:redstone", "ingCount": 1, "cancel": False, "brewTime": 1, "bottles": "awkward", "fuel": 20},
        {"ingredient": "minecraft:stick", "ingCount": 1, "cancel": False, "brewTime": 1, "bottles": "water", "fuel": 20},
        {"ingredient": TEST_FUEL, "ingCount": 1, "cancel": False, "brewTime": 2, "bottles": "glass", "fuel": 20},
        {"ingredient": "minecraft:glowstone_dust", "ingCount": 1, "cancel": False, "brewTime": 1, "bottles": "mixed", "fuel": 20},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            s = {"ingredient": rng.choice([TEST_FUEL, "minecraft:nether_wart", "minecraft:sugar",
                                            "minecraft:glowstone_dust", "minecraft:stick"]),
                 "ingCount": rng.randint(1, 2), "cancel": rng.random() < 0.2,
                 "brewTime": rng.choice([1, 1, 1, 2]),
                 "bottles": rng.choice(["glass", "water", "awkward", "mixed"]),
                 "fuel": rng.randint(1, 20)}
        mode = s["bottles"]
        if mode == "mixed":
            kinds = [rng.choice(["glass", "water", "awkward", "empty"]) for _ in range(3)]
        else:
            n = rng.randint(1, 3)
            kinds = [mode] * n + ["empty"] * (3 - n)
            rng.shuffle(kinds)
        ingredient = {"item": s["ingredient"], "count": s["ingCount"]}
        if s["ingredient"] == TEST_FUEL:
            ingredient["remTag"] = rand_word(rng)
        cases.append({"pos": rand_pos(rng, arena), "slots": kinds, "ingredient": ingredient,
                      "cancel": s["cancel"], "brewTime": s["brewTime"], "fuel": s["fuel"]})
    return cases


_HOPPER_ITEMS = ("minecraft:emerald", "minecraft:iron_ingot", "minecraft:gold_nugget", "minecraft:apple",
                 "minecraft:stick", "minecraft:coal")


def hopper_suck(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"above": "handler", "handler": "items", "hopper": "empty"},
        {"above": "handler", "handler": "empty", "hopper": "empty", "loose": True},
        {"above": "handler", "handler": "items", "hopper": "other"},
        {"above": "handler", "handler": "items", "hopper": "same_partial"},
        {"above": "handler", "handler": "items", "hopper": "full"},
        {"above": "air", "loose": True, "hopper": "empty"},
        {"above": "air", "loose": True, "hopper": "same_partial"},
        {"above": "air", "loose": False, "hopper": "empty"},
        {"above": "chest", "chest": "items", "hopper": "empty"},
        {"above": "chest", "chest": "empty", "hopper": "empty", "loose": True},
        {"above": "handler", "handler": "empty", "hopper": "same_partial", "loose": True},
        {"above": "handler", "handler": "items", "hopper": "empty", "loose": True},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            s = {"above": rng.choice(["handler", "air", "chest"]), "handler": rng.choice(["items", "empty"]),
                 "hopper": rng.choice(["empty", "same_partial", "other", "full"]),
                 "loose": rng.random() < 0.4, "chest": rng.choice(["items", "empty"])}
        item = rng.choice(_HOPPER_ITEMS)
        handler = None
        if s["above"] == "handler":
            handler = {"item": item, "count": rng.randint(1, 64) if s.get("handler") == "items" else 0}
        chest = None
        if s["above"] == "chest" and s.get("chest") == "items":
            chest = [{"slot": slot, "item": rng.choice(_HOPPER_ITEMS), "count": rng.randint(1, 64)}
                     for slot in rng.sample(range(27), rng.randint(1, 3))]
        hopper = None
        state = s["hopper"]
        if state == "same_partial":
            hopper = {"item": item, "count": rng.randint(1, 40)}
        elif state == "other":
            hopper = {"item": rng.choice([x for x in _HOPPER_ITEMS if x != item]), "count": rng.randint(1, 30)}
        elif state == "full":
            hopper = {"item": item, "count": 64}
        loose = None
        if s.get("loose"):
            loose = {"item": rng.choice(_HOPPER_ITEMS), "count": rng.randint(1, 16)}
        cases.append({"pos": rand_pos(rng, arena), "above": s["above"], "handler": handler, "chest": chest,
                      "hopper": hopper, "loose": loose})
    return cases


_HORIZONTAL = ("north", "south", "east", "west")


def serverplayer_sleep(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"time": "night", "sleepEvent": "cancel", "timeEvent": "default"},
        {"time": "day", "sleepEvent": "none", "timeEvent": "allow"},
        {"time": "night", "sleepEvent": "none", "timeEvent": "deny"},
        {"time": "day", "sleepEvent": "none", "timeEvent": "default"},
        {"time": "night", "sleepEvent": "none", "timeEvent": "default"},
        {"time": "night", "sleepEvent": "none", "timeEvent": "allow"},
        {"time": "day", "sleepEvent": "none", "timeEvent": "deny"},
        {"time": "night", "sleepEvent": "cancel", "timeEvent": "allow"},
        {"time": "day", "sleepEvent": "cancel", "timeEvent": "default"},
        {"time": "night", "sleepEvent": "none", "timeEvent": "deny", "gameType": "creative"},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            s = {"time": rng.choice(["day", "night"]), "sleepEvent": rng.choice(["cancel", "none", "none"]),
                 "timeEvent": rng.choice(["default", "allow", "deny"])}
        cases.append({
            "pos": rand_pos(rng, arena),
            "facing": rng.choice(_HORIZONTAL),
            "player": rand_player(rng),
            "dayTime": rng.randint(12542, 23459) if s["time"] == "night" else rng.randint(1000, 11000),
            "sleepEvent": s["sleepEvent"],
            "timeEvent": s["timeEvent"],
            "gameType": s.get("gameType") or rng.choices(["survival", "adventure", "creative"], [8, 1, 1])[0],
        })
    return cases


def structures_fix(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"kind": "registered"},
        {"kind": "registered_upper"},
        {"kind": "namespaced_unknown"},
        {"kind": "namespaced_unknown"},
        {"kind": "namespaced_unknown"},
        {"kind": "vanilla_fortress"},
        {"kind": "vanilla_fortress_upper"},
        {"kind": "vanilla_fortress", "extra": 1},
        {"kind": "namespaced_unknown", "extra": 2},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            s = {"kind": rng.choice(["registered", "registered_upper", "namespaced_unknown", "namespaced_unknown",
                                      "vanilla_fortress", "vanilla_fortress_upper"])}
        kind = s["kind"]
        if kind == "registered":
            ident = "rotcennoc_testmod:legacy_keep"
        elif kind == "registered_upper":
            ident = "ROTCENNOC_TESTMOD:LEGACY_KEEP"
        elif kind == "vanilla_fortress":
            ident = "fortress"
        elif kind == "vanilla_fortress_upper":
            ident = "FORTRESS"
        else:
            ident = f"mod{rand_word(rng)}:{rand_word(rng)}"
        extras = [f"mod{rand_word(rng)}:{rand_word(rng)}" for _ in range(s.get("extra", 0))]
        cases.append({"id": ident, "extras": extras})
    return cases


_ENTITY_KINDS = ("minecraft:pig", "minecraft:cow", "minecraft:sheep", "minecraft:chicken")


def entity_dimension(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"cancel": True, "entity": "minecraft:pig", "source": "overworld", "dest": "end", "removed": False},
        {"cancel": False, "entity": "minecraft:pig", "source": "overworld", "dest": "end", "removed": False},
        {"cancel": True, "entity": "minecraft:cow", "source": "overworld", "dest": "end", "removed": False},
        {"cancel": False, "entity": "minecraft:sheep", "source": "overworld", "dest": "end", "removed": False},
        {"cancel": False, "entity": "minecraft:chicken", "source": "overworld", "dest": "end", "removed": False},
        {"cancel": True, "entity": "minecraft:sheep", "source": "overworld", "dest": "end", "removed": False},
        {"cancel": False, "entity": "minecraft:pig", "source": "overworld", "dest": "overworld", "removed": False},
        {"cancel": False, "entity": "minecraft:cow", "source": "overworld", "dest": "end", "removed": True},
        {"cancel": False, "entity": "minecraft:sheep", "source": "end", "dest": "overworld", "removed": False},
        {"cancel": True, "entity": "minecraft:pig", "source": "end", "dest": "overworld", "removed": False},
        # Task 27: custom ITeleporter passing isVanilla=false into the vanilla reposition lambda.
        {"teleporter": "t27_custom_false", "cancel": False, "entity": "minecraft:pig",
         "source": "overworld", "dest": "end", "removed": False},
        {"teleporter": "t27_custom_false", "cancel": False, "entity": "minecraft:cow",
         "source": "overworld", "dest": "end", "removed": False},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            s = {
                "cancel": rng.random() < 0.4,
                "entity": rng.choice(_ENTITY_KINDS),
                "source": "overworld",
                "dest": rng.choice(["end", "end", "overworld"]),
                "removed": rng.random() < 0.1,
            }
        cases.append({
            "pos": rand_pos(rng, arena),
            "entity": s["entity"],
            "cancel": s["cancel"],
            "source": s.get("source", "overworld"),
            "dest": s.get("dest", "end"),
            "removed": bool(s.get("removed", False)),
            "teleporter": s.get("teleporter") or "vanilla",
        })
    return cases


def living_bed_orientation(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"kind": "none", "entity": "minecraft:pig"},
        {"kind": "vanilla_bed", "entity": "minecraft:pig"},
        {"kind": "custom_bed", "entity": "minecraft:pig"},
        {"kind": "stone", "entity": "minecraft:pig"},
        {"kind": "air", "entity": "minecraft:cow"},
        {"kind": "custom_bed", "entity": "minecraft:sheep"},
        {"kind": "vanilla_bed", "entity": "minecraft:cow"},
        {"kind": "none", "entity": "minecraft:sheep"},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            s = {"kind": rng.choice(["none", "vanilla_bed", "custom_bed", "stone", "air"]),
                 "entity": rng.choice(["minecraft:pig", "minecraft:cow", "minecraft:sheep"])}
        cases.append({"pos": rand_pos(rng, arena), "kind": s["kind"], "entity": s["entity"],
                      "facing": rng.choice(_HORIZONTAL)})
    return cases


def living_start_sleeping(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"kind": "vanilla_bed", "entity": "minecraft:pig"},
        {"kind": "custom_bed", "entity": "minecraft:pig"},
        {"kind": "custom_bed", "entity": "minecraft:cow"},
        {"kind": "custom_bed", "entity": "minecraft:sheep"},
        {"kind": "stone", "entity": "minecraft:pig"},
        {"kind": "air", "entity": "minecraft:pig"},
        {"kind": "vanilla_bed", "entity": "minecraft:sheep"},
        {"kind": "stone", "entity": "minecraft:cow"},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            s = {"kind": rng.choice(["vanilla_bed", "custom_bed", "custom_bed", "stone", "air"]),
                 "entity": rng.choice(["minecraft:pig", "minecraft:cow", "minecraft:sheep"])}
        cases.append({"pos": rand_pos(rng, arena), "kind": s["kind"], "entity": s["entity"],
                      "facing": rng.choice(_HORIZONTAL)})
    return cases


def player_tick(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"sleeping": False, "time": "day", "timeEvent": "default"},
        {"sleeping": False, "time": "night", "timeEvent": "default"},
        {"sleeping": True, "time": "day", "timeEvent": "allow"},
        {"sleeping": True, "time": "day", "timeEvent": "default"},
        {"sleeping": True, "time": "day", "timeEvent": "deny"},
        {"sleeping": True, "time": "night", "timeEvent": "default"},
        {"sleeping": True, "time": "night", "timeEvent": "allow"},
        {"sleeping": True, "time": "night", "timeEvent": "deny"},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            s = {"sleeping": rng.random() < 0.6, "time": rng.choice(["day", "night"]),
                 "timeEvent": rng.choice(["default", "allow", "deny"])}
        cases.append({
            "pos": rand_pos(rng, arena),
            "facing": rng.choice(_HORIZONTAL),
            "player": rand_player(rng),
            "dayTime": rng.randint(12542, 23459) if s["time"] == "night" else rng.randint(1000, 11000),
            "sleeping": s["sleeping"],
            "timeEvent": s["timeEvent"],
        })
    return cases


def bucket_sound(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"kind": kind, "player": has_player}
        for kind in ("custom", "water", "lava", "empty", "t27_lava_no_sound")
        for has_player in (False, True)
    ]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            s = {
                "kind": rng.choice(("custom", "custom", "water", "lava", "empty", "t27_lava_no_sound")),
                "player": rng.random() < 0.5,
            }
        cases.append({
            "pos": rand_pos(rng, arena),
            "kind": s["kind"],
            "player": rand_player(rng) if s["player"] else None,
        })
    return cases


_TOOL_ITEMS = (
    "minecraft:iron_pickaxe", "minecraft:diamond_pickaxe", "minecraft:netherite_pickaxe",
    "minecraft:wooden_pickaxe", "minecraft:stone_pickaxe", "minecraft:iron_axe", "minecraft:diamond_axe",
    "minecraft:iron_shovel", "minecraft:shears", "minecraft:diamond_sword", "minecraft:stick", TEST_ATTR_TOOL,
)
_TOOL_BLOCKS = (
    "minecraft:obsidian", "minecraft:stone", "minecraft:dirt", "minecraft:oak_log", "minecraft:glass",
    "minecraft:diamond_ore", "minecraft:iron_ore", "minecraft:bedrock", "minecraft:stone_bricks",
    "minecraft:gravel",
)


def itemstack_tool(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"item": TEST_ATTR_TOOL, "block": "minecraft:obsidian", "obsidianOk": True},
        {"item": TEST_ATTR_TOOL, "block": "minecraft:obsidian", "obsidianOk": False},
        {"item": TEST_ATTR_TOOL, "block": "minecraft:stone", "obsidianOk": True},
        {"item": TEST_ATTR_TOOL, "block": "minecraft:obsidian", "obsidianOk": True, "boost": True},
        {"item": "minecraft:diamond_pickaxe", "block": "minecraft:obsidian"},
        {"item": "minecraft:iron_pickaxe", "block": "minecraft:obsidian"},
        {"item": "minecraft:iron_pickaxe", "block": "minecraft:stone"},
        {"item": "minecraft:shears", "block": "minecraft:oak_log"},
        {"item": "minecraft:diamond_sword", "block": "minecraft:stone"},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        item = s.get("item") or rng.choice(_TOOL_ITEMS)
        block = s.get("block") or rng.choice(_TOOL_BLOCKS)
        case = {
            "item": item,
            "block": block,
            "obsidianOk": s["obsidianOk"] if "obsidianOk" in s else rng.random() < 0.4,
            "boost": s["boost"] if "boost" in s else rng.random() < 0.3,
            "markerKey": rand_word(rng),
            "marker": rand_word(rng),
        }
        cases.append(case)
    return cases


def recipe_remainder(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"slots": [TEST_FUEL]},
        {"slots": [TEST_FUEL], "count": "many"},
        {"slots": ["minecraft:water_bucket", TEST_FUEL]},
        {"slots": ["minecraft:water_bucket"]},
        {"slots": ["minecraft:lava_bucket", "minecraft:milk_bucket"]},
        {"slots": [None, TEST_FUEL, None]},
        {"slots": ["minecraft:stick", "minecraft:stone", TEST_FUEL]},
        {"slots": [TEST_FUEL, TEST_FUEL]},
        {"slots": [None]},
        {"slots": ["minecraft:honey_bottle", "minecraft:potion", TEST_FUEL]},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            pool = [TEST_FUEL, "minecraft:water_bucket", "minecraft:lava_bucket", "minecraft:stick", None]
            s = {"slots": [rng.choice(pool) for _ in range(rng.randint(1, 4))]}
        slots = []
        for entry in s["slots"]:
            if entry is None:
                slots.append(None)
                continue
            stack = {"item": entry, "count": 1}
            if entry == TEST_FUEL:
                stack["count"] = rng.randint(2, 5) if s.get("count") == "many" else rng.randint(1, 3)
                stack["remTag"] = rand_word(rng)
            else:
                stack["count"] = rng.randint(1, 2)
            slots.append(stack)
        if not s.get("count") and rng.random() < 0.3:
            rng.shuffle(slots)
        cases.append({"slots": slots})
    return cases


def levelchunk_be(rng: random.Random, count: int, arena: dict) -> list[dict]:
    strata = [
        {"steps": ["imm"]},
        {"steps": ["imm", "removed", "imm"]},
        {"steps": ["imm", "removed", "check"]},
        {"steps": ["imm", "removed", "queued"]},
        {"steps": ["imm", "imm"]},
        {"steps": ["check"], "noBe": True},
        {"steps": ["queued"], "noBe": True},
        {"steps": ["imm", "removed", "imm", "removed", "imm"]},
        {"steps": ["imm", "removed", "imm", "check"]},
        {"steps": ["imm", "removed", "removed", "imm"]},
    ]
    cases = []
    for s in stratified(rng, count, strata):
        if not s:
            s = {"steps": [rng.choice(["imm", "imm", "check", "queued", "removed"]) for _ in range(rng.randint(1, 5))]}
        cases.append({"pos": rand_pos(rng, arena), "steps": s["steps"], "entityBlock": not s.get("noBe", False)})
    return cases


GENERATORS = {
    "destroy_block": destroy_block,
    "furnace_tick": furnace_tick,
    "tag_load": tag_load,
    "attr_modifiers": attr_modifiers,
    "loot_pools": loot_pools,
    "loot_ctor": loot_ctor,
    "loot_freeze": loot_freeze,
    "loot_get_pool": loot_get_pool,
    "loot_random_items": loot_random_items,
    "loot_validate": loot_validate,
    "loot_remove_pool": loot_remove_pool,
    "loot_serializer": loot_serializer,
    "registry_codecs": registry_codecs,
    "tagfile_remove": tagfile_remove,
    "furnace_is_fuel": furnace_is_fuel,
    "furnace_burn_duration": furnace_burn_duration,
    "brewing_brew": brewing_brew,
    "hopper_suck": hopper_suck,
    "serverplayer_sleep": serverplayer_sleep,
    "structures_fix": structures_fix,
    "entity_dimension": entity_dimension,
    "living_bed_orientation": living_bed_orientation,
    "living_start_sleeping": living_start_sleeping,
    "player_tick": player_tick,
    "bucket_sound": bucket_sound,
    "itemstack_tool": itemstack_tool,
    "recipe_remainder": recipe_remainder,
    "levelchunk_be": levelchunk_be,
}
# Generators whose cases act at block positions, inside their scenario's arena.
POSITIONAL = frozenset({
    "destroy_block", "furnace_tick", "furnace_burn_duration", "brewing_brew", "hopper_suck",
    "serverplayer_sleep", "entity_dimension", "living_bed_orientation", "living_start_sleeping", "player_tick",
    "bucket_sound", "levelchunk_be",
})
