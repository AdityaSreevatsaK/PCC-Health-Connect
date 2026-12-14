"""Reject permissive verification metadata and changes to a reviewed seed's hashes."""
import argparse
from pathlib import Path
import re
import xml.etree.ElementTree as ET

NS = "{https://schema.gradle.org/dependency-verification}"
LIMIT = 8 * 1024 * 1024
SHA = re.compile(r"[0-9a-fA-F]{64}\Z")


def read_bounded(path):
    path = Path(path)
    if path.is_symlink() or not path.is_file() or not 0 < path.stat().st_size <= LIMIT:
        raise ValueError("expected bounded regular metadata file")
    return path.read_bytes()


def checked_hashes(path):
    raw = read_bounded(path)
    if b"<!DOCTYPE" in raw.upper() or b"<!ENTITY" in raw.upper():
        raise ValueError("XML declarations forbidden")
    root = ET.fromstring(raw)
    if root.tag != NS + "verification-metadata":
        raise ValueError("unexpected verification metadata namespace")
    if sorted(c.tag for c in root) != sorted([NS + "configuration", NS + "components"]):
        raise ValueError("unexpected metadata root sections")
    config = root.find(NS + "configuration")
    if sorted(c.tag for c in config) != sorted([NS + "verify-metadata", NS + "verify-signatures"]):
        raise ValueError("unreviewed verification configuration or trust exception")
    if config.findtext(NS + "verify-metadata") != "true" or config.findtext(NS + "verify-signatures") != "false":
        raise ValueError("strict SHA-256 metadata verification required")
    hashes = {}
    for component in root.find(NS + "components"):
        if component.tag != NS + "component" or set(component.attrib) != {"group", "name", "version"} or not all(component.attrib.values()):
            raise ValueError("invalid component")
        for artifact in component:
            if artifact.tag != NS + "artifact" or set(artifact.attrib) != {"name"} or not artifact.get("name"):
                raise ValueError("invalid artifact")
            if len(artifact) != 1 or artifact[0].tag != NS + "sha256" or not SHA.fullmatch(artifact[0].get("value", "")):
                raise ValueError("exactly one SHA-256 required per artifact")
            if len(artifact[0]) or not set(artifact[0].attrib) <= {"value", "origin", "reason"}:
                raise ValueError("unreviewed alternate hash or checksum element")
            key = tuple(component.get(k) for k in ("group", "name", "version")) + (artifact.get("name"),)
            if key in hashes:
                raise ValueError("duplicate verification artifact")
            hashes[key] = artifact[0].get("value").lower()
    if not hashes:
        raise ValueError("empty verification metadata")
    return hashes


def preserve_seed(seed, candidate):
    prior, current = checked_hashes(seed), checked_hashes(candidate)
    if any(current.get(key) != value for key, value in prior.items()):
        raise ValueError("reviewed checksum removed or changed")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("metadata")
    parser.add_argument("--seed")
    parser.add_argument("--lock")
    args = parser.parse_args()
    checked_hashes(args.metadata)
    if args.seed:
        preserve_seed(args.seed, args.metadata)
    if args.lock:
        read_bounded(args.lock)
    print("PASS bounded metadata structure and reviewed checksum preservation")
