"""Unit tests for Task 25 cross-reference bytecode evidence classifiers."""

from __future__ import annotations

import io
import json
import struct
import tempfile
import unittest
import zipfile
from pathlib import Path

import verify_cross_refs as vcr


def _make_interface_class(
    internal_name: str,
    methods: list[tuple[str, str]],
    super_ifaces: list[str] | None = None,
) -> bytes:
    super_ifaces = super_ifaces or []
    utf8s = [internal_name, "java/lang/Object", *super_ifaces]
    for m_name, m_desc in methods:
        utf8s.extend([m_name, m_desc])
    utf8_idx: dict[str, int] = {}
    cp_entries: list[bytes] = []
    idx = 1
    for s in utf8s:
        if s not in utf8_idx:
            raw = s.encode("utf-8")
            cp_entries.append(struct.pack(">BH", 1, len(raw)) + raw)
            utf8_idx[s] = idx
            idx += 1
    cls_idx: dict[str, int] = {}
    for cname in [internal_name, "java/lang/Object", *super_ifaces]:
        if cname not in cls_idx:
            cp_entries.append(struct.pack(">BH", 7, utf8_idx[cname]))
            cls_idx[cname] = idx
            idx += 1
    out = bytearray()
    out += struct.pack(">IHHH", 0xCAFEBABE, 0, 61, idx)
    for e in cp_entries:
        out += e
    out += struct.pack(
        ">HHHH",
        0x0601,
        cls_idx[internal_name],
        cls_idx["java/lang/Object"],
        len(super_ifaces),
    )
    for sif in super_ifaces:
        out += struct.pack(">H", cls_idx[sif])
    out += struct.pack(">H", 0)
    out += struct.pack(">H", len(methods))
    for m_name, m_desc in methods:
        out += struct.pack(">HHHH", 0x0401, utf8_idx[m_name], utf8_idx[m_desc], 0)
    out += struct.pack(">H", 0)
    return bytes(out)


class T25CrossRefClassifierTests(unittest.TestCase):
    def test_mixinextras_and_fabric_api_bytecode_verification(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            td_path = Path(td)
            me_buf = io.BytesIO()
            with zipfile.ZipFile(me_buf, "w") as mez:
                for rname in ("LocalRef", "LocalIntRef", "LocalBooleanRef", "LocalFloatRef"):
                    iname = f"com/llamalad7/mixinextras/sugar/ref/{rname}"
                    mez.writestr(
                        f"{iname}.class",
                        _make_interface_class(iname, [("get", "()Ljava/lang/Object;")]),
                    )
            loader_jar = td_path / "fabric-loader.jar"
            with zipfile.ZipFile(loader_jar, "w") as lz:
                lz.writestr("META-INF/jars/mixinextras-fabric.jar", me_buf.getvalue())

            refs = vcr.load_verified_mixinextras_localrefs("client", cp_entries=[str(loader_jar)])
            self.assertIn(
                "com/llamalad7/mixinextras/sugar/impl/ref/generated/LocalRefImpl",
                refs,
            )

            mod_buf = io.BytesIO()
            with zipfile.ZipFile(mod_buf, "w") as mz:
                mz.writestr(
                    "fabric.mod.json",
                    json.dumps(
                        {
                            "schemaVersion": 1,
                            "id": "fabric-screen-handler-api-v1",
                            "environment": "*",
                            "custom": {
                                "loom:injected_interfaces": {
                                    "net/minecraft/class_3908": [
                                        "net/fabricmc/fabric/api/screenhandler/v1/FabricScreenHandlerFactory"
                                    ]
                                }
                            },
                        }
                    ),
                )
                mz.writestr(
                    "net/fabricmc/fabric/api/screenhandler/v1/FabricScreenHandlerFactory.class",
                    _make_interface_class(
                        "net/fabricmc/fabric/api/screenhandler/v1/FabricScreenHandlerFactory",
                        [("shouldCloseCurrentScreen", "()Z")],
                    ),
                )
            fapi_jar = td_path / "fabric-api.jar"
            with zipfile.ZipFile(fapi_jar, "w") as fz:
                fz.writestr("META-INF/jars/screen-handler.jar", mod_buf.getvalue())

            srv_methods = vcr.load_verified_fabric_api_injected_methods("server", fapi_jar)
            self.assertEqual(
                vcr.classify_caller(
                    "server",
                    "patched_vanilla",
                    "MISSING_CLASS",
                    "com/llamalad7/mixinextras/sugar/impl/ref/generated/LocalRefImpl",
                    "net/minecraft/class_3222#method_14257()V",
                    set(),
                    post_mixin_targets={"net/minecraft/class_3222"},
                    verified_mixinextras_refs=refs,
                    verified_fabric_api_methods=srv_methods,
                ),
                "t25_mixinextras_generated_localref",
            )
            self.assertEqual(
                vcr.classify_caller(
                    "server",
                    "patched_vanilla",
                    "MISSING_METHOD",
                    "net/minecraft/class_3908#shouldCloseCurrentScreen()Z",
                    "net/minecraft/class_3222#redirect$zkl000$fabric(Lnet/minecraft/class_3908;)V",
                    set(),
                    post_mixin_targets={"net/minecraft/class_3222"},
                    verified_mixinextras_refs=refs,
                    verified_fabric_api_methods=srv_methods,
                ),
                "t25_fabric_api_untransformed_iface_target",
            )
            self.assertIsNone(
                vcr.classify_caller(
                    "server",
                    "patched_vanilla",
                    "MISSING_METHOD",
                    "net/minecraft/class_3908#unverifiedMethod()Z",
                    "net/minecraft/class_3222#redirect$zkl000$fabric(Lnet/minecraft/class_3908;)V",
                    set(),
                    post_mixin_targets={"net/minecraft/class_3222"},
                    verified_mixinextras_refs=refs,
                    verified_fabric_api_methods=srv_methods,
                )
            )
            self.assertIsNone(
                vcr.classify_caller(
                    "server",
                    "patched_vanilla",
                    "INACCESSIBLE_FIELD",
                    "net/minecraft/class_3908.foo:I",
                    "net/minecraft/class_3222#bar()V",
                    set(),
                    post_mixin_targets={"net/minecraft/class_3222"},
                    verified_mixinextras_refs=refs,
                    verified_fabric_api_methods=srv_methods,
                )
            )


if __name__ == "__main__":
    unittest.main()
