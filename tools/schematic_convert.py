#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (c) 2026 New Frontiers contributors

"""Read Litematica .litematic and vanilla structure .nbt files and convert them into
New Frontiers building-definition JSON blocks (or inspect their palette/dimensions).

Only parses NBT data; never executes any strings or code from downloaded files.
"""
import argparse
import gzip
import json
import math
import os
import struct
import sys

TAG_END = 0
TAG_BYTE = 1
TAG_SHORT = 2
TAG_INT = 3
TAG_LONG = 4
TAG_FLOAT = 5
TAG_DOUBLE = 6
TAG_BYTE_ARRAY = 7
TAG_STRING = 8
TAG_LIST = 9
TAG_COMPOUND = 10
TAG_INT_ARRAY = 11
TAG_LONG_ARRAY = 12


class NbtReader:
    def __init__(self, data):
        self.data = data
        self.pos = 0

    def read(self, n):
        if self.pos + n > len(self.data):
            raise ValueError("truncated NBT")
        out = self.data[self.pos:self.pos + n]
        self.pos += n
        return out

    def u8(self):
        return self.read(1)[0]

    def i8(self):
        return struct.unpack(">b", self.read(1))[0]

    def i16(self):
        return struct.unpack(">h", self.read(2))[0]

    def u16(self):
        return struct.unpack(">H", self.read(2))[0]

    def i32(self):
        return struct.unpack(">i", self.read(4))[0]

    def i64(self):
        return struct.unpack(">q", self.read(8))[0]

    def f32(self):
        return struct.unpack(">f", self.read(4))[0]

    def f64(self):
        return struct.unpack(">d", self.read(8))[0]

    def string(self):
        length = self.u16()
        return self.read(length).decode("utf-8", "replace")

    def payload(self, tag):
        if tag == TAG_BYTE:
            return self.i8()
        if tag == TAG_SHORT:
            return self.i16()
        if tag == TAG_INT:
            return self.i32()
        if tag == TAG_LONG:
            return self.i64()
        if tag == TAG_FLOAT:
            return self.f32()
        if tag == TAG_DOUBLE:
            return self.f64()
        if tag == TAG_BYTE_ARRAY:
            n = self.i32()
            return list(self.read(n))
        if tag == TAG_STRING:
            return self.string()
        if tag == TAG_LIST:
            item_type = self.u8()
            length = self.i32()
            if length < 0 or length > 50_000_000:
                raise ValueError("invalid NBT list length")
            return [self.payload(item_type) for _ in range(length)]
        if tag == TAG_COMPOUND:
            out = {}
            while True:
                child_type = self.u8()
                if child_type == TAG_END:
                    break
                name = self.string()
                out[name] = self.payload(child_type)
            return out
        if tag == TAG_INT_ARRAY:
            n = self.i32()
            if n < 0 or n > 50_000_000:
                raise ValueError("invalid int array length")
            return list(struct.unpack(">" + "i" * n, self.read(4 * n)))
        if tag == TAG_LONG_ARRAY:
            n = self.i32()
            if n < 0 or n > 50_000_000:
                raise ValueError("invalid long array length")
            return list(struct.unpack(">" + "q" * n, self.read(8 * n)))
        raise ValueError("unknown NBT tag %d" % tag)


def read_nbt_file(path):
    with open(path, "rb") as f:
        raw = f.read(2)
    data = gzip.open(path, "rb").read() if raw == b"\x1f\x8b" else open(path, "rb").read()
    reader = NbtReader(data)
    root_type = reader.u8()
    if root_type != TAG_COMPOUND:
        raise ValueError("root is not a compound")
    root_name = reader.string()
    root = reader.payload(TAG_COMPOUND)
    return root_name, root


def decode_litematic(root):
    schematic = root.get("Schematic", root)
    meta = schematic.get("Metadata", {})
    regions = schematic.get("Regions", {})
    min_x = min_y = min_z = 0
    max_x = max_y = max_z = 0
    boxes = []
    for name, region in regions.items():
        pos = region.get("Position", {})
        size = region.get("Size", {})
        x0, y0, z0 = int(pos.get("x", 0)), int(pos.get("y", 0)), int(pos.get("z", 0))
        sx, sy, sz = int(size.get("x", 0)), int(size.get("y", 0)), int(size.get("z", 0))
        if sx < 0:
            x0 += sx
            sx = -sx
        if sy < 0:
            y0 += sy
            sy = -sy
        if sz < 0:
            z0 += sz
            sz = -sz
        boxes.append((x0, y0, z0, sx, sy, sz, region))
        min_x, min_y, min_z = min(min_x, x0), min(min_y, y0), min(min_z, z0)
        max_x = max(max_x, x0 + sx)
        max_y = max(max_y, y0 + sy)
        max_z = max(max_z, z0 + sz)
    width, height, depth = max_x - min_x, max_y - min_y, max_z - min_z
    blocks = []
    for x0, y0, z0, sx, sy, sz, region in boxes:
        palette = region.get("BlockStatePalette", [])
        states = region.get("BlockStates", [])
        if not palette:
            continue
        bits = max(2, (len(palette) - 1).bit_length())
        total = sx * sy * sz
        mask = (1 << bits) - 1
        # Litematica BitArray: contiguous little-endian bit stream across long values;
        # an entry may cross a long boundary. Index order x + z*sx + y*sx*sz.
        unsigned_longs = [value & 0xFFFFFFFFFFFFFFFF for value in states]
        def value_at(index):
            start = index * bits
            long_index = start >> 6
            offset = start & 63
            if long_index >= len(unsigned_longs):
                raise ValueError("litematic block state array shorter than volume")
            value = unsigned_longs[long_index] >> offset
            if offset + bits > 64:
                if long_index + 1 >= len(unsigned_longs):
                    raise ValueError("litematic block state array truncated at long boundary")
                value |= unsigned_longs[long_index + 1] << (64 - offset)
            return value & mask
        for y in range(sy):
            for z in range(sz):
                for x in range(sx):
                    index = x + z * sx + y * sx * sz
                    state = palette[value_at(index)]
                    name = state.get("Name", "minecraft:air")
                    props = state.get("Properties", {})
                    if name == "minecraft:air" or name == "minecraft:cave_air" or name == "minecraft:void_air":
                        continue
                    prop_str = ""
                    if props:
                        prop_str = "[" + ",".join(f"{k}={props[k]}" for k in sorted(props)) + "]"
                    blocks.append({
                        "x": x0 - min_x + x,
                        "y": y0 - min_y + y,
                        "z": z0 - min_z + z,
                        "block": name + prop_str,
                        "id": name,
                    })
    return {
        "format": "litematic",
        "name": meta.get("Name", ""),
        "author": meta.get("Author", ""),
        "description": meta.get("Description", ""),
        "data_version": schematic.get("MinecraftDataVersion", 0),
        "size": [width, height, depth],
        "blocks": blocks,
    }


def benign_block_entity_nbt(data):
    """True when block entity NBT carries only id/empty defaults (no game-state information)."""
    for key, value in data.items():
        if key == "id":
            continue
        if key == "Items" and isinstance(value, list) and len(value) == 0:
            continue
        if key in ("CookingTimes", "CookingTotalTimes") and isinstance(value, list) \
                and all(v == 0 for v in value):
            continue
        return False
    return True


def decode_structure(root):
    # Vanilla structure NBT (.nbt) root compound with size/palette/blocks
    if len(root.get("size", [])) != 3 or any(not isinstance(v, int) or v <= 0 for v in root.get("size", [])):
        raise ValueError("invalid structure NBT dimensions")
    size = root.get("size", [0, 0, 0])
    palette = root.get("palette", [])
    if not isinstance(palette, list) or not palette:
        raise ValueError("structure NBT palette is missing or empty")
    raw_blocks = root.get("blocks", [])
    if not isinstance(raw_blocks, list):
        raise ValueError("structure NBT blocks list is missing")
    blocks = []
    entities = []
    prefilled = 0
    significant_nbt = 0
    for raw_index, entry in enumerate(raw_blocks):
        if not isinstance(entry, dict):
            raise ValueError("structure block entry %d is not a compound" % raw_index)
        pos = entry.get("pos", [0, 0, 0])
        if not isinstance(pos, list) or len(pos) != 3 or any(not isinstance(v, int) for v in pos):
            raise ValueError("structure block entry %d has malformed pos" % raw_index)
        x, y, z = int(pos[0]), int(pos[1]), int(pos[2])
        if x < 0 or y < 0 or z < 0 or x >= int(size[0]) or y >= int(size[1]) or z >= int(size[2]):
            raise ValueError("structure block entry %d position %s is outside size %s" % (raw_index, pos, size))
        state_index = entry.get("state", 0)
        if not isinstance(state_index, int) or state_index < 0 or state_index >= len(palette):
            raise ValueError("structure block entry %d has invalid palette index %r" % (raw_index, state_index))
        state = palette[state_index]
        if not isinstance(state, dict) or not isinstance(state.get("Name", ""), str):
            raise ValueError("structure palette entry %d is malformed" % state_index)
        name = state.get("Name", "minecraft:air")
        props = state.get("Properties", {})
        if not isinstance(props, dict):
            raise ValueError("structure palette entry %d has malformed Properties" % state_index)
        nbt_data = entry.get("nbt")
        if nbt_data is not None:
            if not isinstance(nbt_data, dict):
                raise ValueError("structure block entry %d has malformed block entity NBT" % raw_index)
            items = nbt_data.get("Items", [])
            item_count = len(items) if isinstance(items, list) else 0
            prefilled += item_count
            entities.append({"id": nbt_data.get("id", ""), "pos": [x, y, z],
                             "item_count": item_count,
                             "keys": sorted(k for k in nbt_data.keys() if k != "id")})
            if not benign_block_entity_nbt(nbt_data):
                significant_nbt += 1
        if name in ("minecraft:air", "minecraft:cave_air", "minecraft:void_air"):
            continue
        prop_str = ("[" + ",".join(f"{k}={props[k]}" for k in sorted(props)) + "]") if props else ""
        blocks.append({"x": x, "y": y, "z": z, "block": name + prop_str, "id": name})
    return {"format": "structure_nbt", "name": "", "author": "", "description": "",
            "data_version": root.get("DataVersion", 0), "size": [int(size[0]), int(size[1]), int(size[2])],
            "blocks": blocks, "block_entities": entities,
            "prefilled_inventory_entries": prefilled,
            "block_entity_nbt_entries": significant_nbt}


def read_varint(data, pos):
    value = 0
    shift = 0
    while True:
        if pos >= len(data):
            raise ValueError("truncated varint block data")
        byte = data[pos]
        pos += 1
        value |= (byte & 0x7F) << shift
        if not (byte & 0x80):
            return value, pos
        shift += 7
        if shift > 35:
            raise ValueError("varint block id too large")


def decode_schem(root):
    schematic = root.get("Schematic", root)
    width = int(schematic.get("Width", 0))
    height = int(schematic.get("Height", 0))
    length = int(schematic.get("Length", 0))
    palette = schematic.get("Palette", {})
    if width <= 0 or height <= 0 or length <= 0 or not palette:
        raise ValueError("invalid Sponge schematic dimensions/palette")
    id_to_state = {}
    for state, state_id in palette.items():
        if not isinstance(state_id, int):
            continue
        id_to_state[state_id] = state
    raw = schematic.get("BlockData", [])
    encoded = bytes((v & 0xFF) for v in raw)
    total = width * height * length
    ids = []
    pos = 0
    for _ in range(total):
        value, pos = read_varint(encoded, pos)
        ids.append(value)
    blocks = []
    for y in range(height):
        for z in range(length):
            for x in range(width):
                index = x + z * width + y * width * length
                state = id_to_state.get(ids[index], "minecraft:air")
                state = state.strip()
                if state.startswith("minecraft:air") or state.startswith("minecraft:cave_air") or state.startswith("minecraft:void_air"):
                    continue
                if not state.startswith("minecraft:"):
                    state = "minecraft:" + state
                block_id = state.split("[")[0]
                blocks.append({"x": x, "y": y, "z": z, "block": state, "id": block_id})
    entities = []
    prefilled = 0
    for entry in schematic.get("BlockEntities", []):
        data = entry.get("Data", {})
        items = data.get("Items", []) if isinstance(data, dict) else []
        if isinstance(items, list) and len(items) > 0:
            prefilled += len(items)
        entities.append({"id": entry.get("Id", ""), "pos": entry.get("Pos", []),
                         "item_count": len(items) if isinstance(items, list) else 0})
    meta = schematic.get("Metadata", {})
    return {
        "format": "sponge_schem",
        "name": meta.get("Name", "") if isinstance(meta, dict) else "",
        "author": meta.get("Author", "") if isinstance(meta, dict) else "",
        "description": meta.get("Description", "") if isinstance(meta, dict) else "",
        "data_version": schematic.get("DataVersion", 0),
        "size": [width, height, length],
        "blocks": blocks,
        "block_entities": entities,
        "prefilled_inventory_entries": prefilled,
    }


def inspect(path):
    _, root = read_nbt_file(path)
    if "Schematic" in root or "Regions" in root:
        if "Regions" in root:
            return decode_litematic(root)
        if "Width" in root.get("Schematic", root) and "Palette" in root.get("Schematic", root):
            return decode_schem(root)
    if "Width" in root and "Palette" in root and "BlockData" in root:
        return decode_schem(root)
    if "palette" in root and "blocks" in root:
        return decode_structure(root)
    return {"format": "unknown", "root_keys": sorted(root.keys())}


DIRECTIONS = ("north", "east", "south", "west")


def rotate_direction(value, steps):
    if value not in DIRECTIONS:
        return value
    return DIRECTIONS[(DIRECTIONS.index(value) + steps) % 4]


def rotate_block_state(state, steps):
    """Rotate a vanilla block-state string clockwise by steps*90 degrees."""
    steps %= 4
    if steps == 0 or "[" not in state:
        return state
    base, props = state.split("[", 1)
    props = props[:-1]
    parts = []
    for pair in props.split(","):
        if "=" not in pair:
            parts.append(pair)
            continue
        key, value = pair.split("=", 1)
        if key == "facing":
            value = rotate_direction(value, steps)
        elif key == "axis" and steps % 2 == 1:
            value = {"x": "z", "z": "x"}.get(value, value)
        elif key in DIRECTIONS:
            # Compact neighbour booleans used by fences, panes, walls, redstone, vines.
            old_dir = key
            new_dir = DIRECTIONS[(DIRECTIONS.index(old_dir) + steps) % 4]
            key = new_dir
        elif key == "rotation":
            try:
                value = str((int(value) + steps * 4) % 16)
            except ValueError:
                pass
        parts.append(f"{key}={value}")
    parts.sort(key=lambda p: p.split("=", 1)[0])
    return base + "[" + ",".join(parts) + "]"


def rotate_blocks(info, steps):
    steps %= 4
    if steps == 0:
        return info
    w, h, d = info["size"]
    new_w, new_d = (d, w) if steps % 2 == 1 else (w, d)
    out_blocks = []
    for b in info["blocks"]:
        x, y, z = b["x"], b["y"], b["z"]
        if steps == 1:
            x, z = d - 1 - z, x
        elif steps == 2:
            x, z = w - 1 - x, d - 1 - z
        else:
            x, z = z, w - 1 - x
        out_blocks.append({
            "x": x, "y": y, "z": z,
            "block": rotate_block_state(b["block"], steps),
            "id": b["id"],
        })
    result = dict(info)
    result["size"] = [new_w, h, new_d]
    result["blocks"] = out_blocks
    result["rotation"] = (info.get("rotation", 0) + steps * 90) % 360
    return result


def crop_blocks(info, crop):
    x0, y0, z0, x1, y1, z1 = crop
    w, h, d = info["size"]
    if not (0 <= x0 < x1 <= w and 0 <= y0 < y1 <= h and 0 <= z0 < z1 <= d):
        raise SystemExit("crop bounds outside structure size")
    out_blocks = []
    for b in info["blocks"]:
        x, y, z = b["x"], b["y"], b["z"]
        if x0 <= x < x1 and y0 <= y < y1 and z0 <= z < z1:
            out_blocks.append(dict(b, x=x - x0, y=y - y0, z=z - z0))
    result = dict(info)
    result["size"] = [x1 - x0, y1 - y0, z1 - z0]
    result["blocks"] = out_blocks
    result["crop"] = list(crop)
    return result


def canonical_item_id(block_id):
    # Map block-state ids whose item id differs from the block id. Kept explicit and auditable.
    mapping = {
        "minecraft:oak_wall_sign": "minecraft:oak_sign",
        "minecraft:spruce_wall_sign": "minecraft:spruce_sign",
        "minecraft:birch_wall_sign": "minecraft:birch_sign",
        "minecraft:jungle_wall_sign": "minecraft:jungle_sign",
        "minecraft:acacia_wall_sign": "minecraft:acacia_sign",
        "minecraft:dark_oak_wall_sign": "minecraft:dark_oak_sign",
        "minecraft:crimson_wall_sign": "minecraft:crimson_sign",
        "minecraft:warped_wall_sign": "minecraft:warped_sign",
        "minecraft:bamboo_wall_sign": "minecraft:bamboo_sign",
        "minecraft:wall_torch": "minecraft:torch",
        "minecraft:redstone_wall_torch": "minecraft:redstone_torch",
        "minecraft:soul_wall_torch": "minecraft:soul_torch",
    }
    return mapping.get(block_id, block_id)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("input")
    parser.add_argument("--inspect", action="store_true")
    parser.add_argument("--out", help="output building JSON")
    parser.add_argument("--id", help="building resource id, e.g. newfrontiers:bloxelizer_simple_house")
    parser.add_argument("--display-name", default="")
    parser.add_argument("--category", default="HOUSING")
    parser.add_argument("--stage", default="camp")
    parser.add_argument("--entrance", default="0,1,0", help="x,y,z relative offset")
    parser.add_argument("--residential-capacity", type=int, default=0)
    parser.add_argument("--workplace-jobs", type=int, default=0)
    parser.add_argument("--zone", default="residential")
    parser.add_argument("--priority", type=int, default=100)
    parser.add_argument("--rotate", type=int, default=0, choices=[0, 90, 180, 270],
                        help="clockwise rotation in degrees (applied before crop)")
    parser.add_argument("--crop", default="",
                        help="half-open x0,y0,z0,x1,y1,z1 crop applied after rotation")
    parser.add_argument("--unique", action="store_true")
    parser.add_argument("--functional-containers", action="store_true",
                        help="record chest/barrel/furnace offsets as functional_offsets")
    parser.add_argument("--author", default="")
    parser.add_argument("--source-url", default="")
    parser.add_argument("--license-status", default="not verified; external local asset only")
    args = parser.parse_args()
    info = inspect(args.input)
    if args.inspect or not args.out:
        palette = {}
        for b in info.get("blocks", []):
            palette[b["block"]] = palette.get(b["block"], 0) + 1
        print(json.dumps({
            "format": info.get("format"), "name": info.get("name"), "author": info.get("author"),
            "description": info.get("description"), "data_version": info.get("data_version"),
            "size": info.get("size"), "block_count": len(info.get("blocks", [])),
            "block_entities": len(info.get("block_entities", [])),
            "prefilled_inventory_entries": info.get("prefilled_inventory_entries", 0),
            "block_entity_nbt_entries": info.get("block_entity_nbt_entries", 0),
            "palette": dict(sorted(palette.items())),
        }, indent=2))
        return
    if args.inspect:
        return
    info = inspect(args.input)
    if "size" not in info:
        raise SystemExit("unsupported schematic format: " + str(info))
    if info.get("prefilled_inventory_entries", 0) > 0:
        raise SystemExit("refusing to convert schematic with prefilled inventories/entities")
    if info.get("block_entity_nbt_entries", 0) > 0:
        raise SystemExit("refusing to convert structure with block entity NBT that building JSON cannot preserve; "
                         "inspect and strip it deliberately first")
    info = rotate_blocks(info, (args.rotate // 90) % 4)
    if args.crop:
        crop = [int(v) for v in args.crop.split(",")]
        if len(crop) != 6:
            raise SystemExit("crop must be x0,y0,z0,x1,y1,z1")
        info = crop_blocks(info, crop)
    size = info["size"]
    blocks = []
    functional = []
    for b in info["blocks"]:
        item_id = canonical_item_id(b["id"])
        blocks.append({"pos": [b["x"], b["y"], b["z"]], "block": b["block"], "item": item_id})
        if args.functional_containers and b["id"] in {
                "minecraft:chest", "minecraft:trapped_chest", "minecraft:barrel",
                "minecraft:furnace", "minecraft:smoker", "minecraft:blast_furnace"}:
            functional.append([b["x"], b["y"], b["z"]])
    functional.sort(key=lambda p: (p[1], p[0], p[2]))
    entrance = [int(v) for v in args.entrance.split(",")]
    if entrance[0] < 0 or entrance[1] < 0 or entrance[2] < 0 or entrance[0] >= size[0] or entrance[1] >= size[1] or entrance[2] >= size[2]:
        raise SystemExit("entrance offset outside structure bounds")
    building = {
        "id": args.id or ("newfrontiers:schematic_" + os.path.splitext(os.path.basename(args.input))[0].lower().replace(" ", "_")),
        "display_name": args.display_name or info.get("name") or os.path.basename(args.input),
        "description": (info.get("description") or "").strip(),
        "category": args.category,
        "stage": args.stage,
        "cultures": [],
        "blocs": [],
        "placement_policy": "AIR_ONLY",
        "purpose": args.zone,
        "unique": bool(args.unique),
        "requires_create": False,
        "priority": args.priority,
        "source": f"Converted from {info.get('format')} source: {os.path.basename(args.input)} "
                  f"(author: {args.author or info.get('author', '')}; rotation {info.get('rotation', 0)} deg; "
                  f"license: {args.license_status})",
        "source_file": os.path.basename(args.input),
        "source_format": info.get("format"),
        "source_data_version": info.get("data_version"),
        "source_author": args.author or info.get("author", ""),
        "source_url": args.source_url,
        "source_license": args.license_status,
        "rotation_degrees": info.get("rotation", 0),
        "crop": info.get("crop", []),
        "version": 1,
        "zone": args.zone,
        "entrance_offset": entrance,
        "functional_offsets": functional,
        "residential_capacity": args.residential_capacity,
        "workplace_jobs": args.workplace_jobs,
        "structure": {
            "size": size,
            "blocks": blocks,
            "material_overrides": {}
        }
    }
    with open(args.out, "w", encoding="utf-8") as f:
        json.dump(building, f, indent=2)
    print("wrote", args.out, "blocks", len(blocks), "size", size)


if __name__ == "__main__":
    main()
