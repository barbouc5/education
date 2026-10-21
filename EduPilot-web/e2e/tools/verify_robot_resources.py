#!/usr/bin/env python3
"""Static, read-only Robot resource verifier. JSON is read from stdin and returned on stdout."""
import hashlib, json, re, sys
from pathlib import Path
from robot.api import get_model

ROOT = Path("/catalog/resources")
ALLOWED_LIBRARIES = {"Browser"}
MAX_FILES, MAX_BYTES, MAX_IMPORT_DEPTH = 64, 1_048_576, 12
CELL, VARIABLE = re.compile(r"(?: {2,}|\t+)"), re.compile(r"[$@&%]\{")

def norm(value): return re.sub(r"[ _]", "", value).casefold()
def add(errors, code, path, message): errors.append({"code": code, "path": path, "message": message})
def split(line): return [part.strip() for part in CELL.split(line.strip()) if part.strip()]
def safe_relative(value):
    if not isinstance(value, str) or not value or len(value) > 240 or "\\" in value or VARIABLE.search(value): return None
    path = Path(value)
    return path if not path.is_absolute() and ".." not in path.parts and path.suffix.lower() in (".robot", ".resource") else None

def resolve(relative, errors, label):
    try:
        current = ROOT
        for part in relative.parts:
            current = current / part
            if current.is_symlink(): add(errors, "SYMLINK_FORBIDDEN", label, "Lien symbolique interdit"); return None
        root, resolved = ROOT.resolve(strict=True), (ROOT / relative).resolve(strict=True)
        if root not in resolved.parents or not resolved.is_file(): add(errors, "RESOURCE_PATH_FORBIDDEN", label, "Chemin hors des ressources autorisees"); return None
        if resolved.stat().st_size > MAX_BYTES: add(errors, "RESOURCE_TOO_LARGE", label, "Ressource trop volumineuse"); return None
        return resolved
    except FileNotFoundError: add(errors, "RESOURCE_NOT_FOUND", label, "Ressource introuvable dans le volume Runner")
    except OSError: add(errors, "RESOURCE_PATH_FORBIDDEN", label, "Chemin de ressource invalide")
    return None

def parse_file(file_path, errors, label):
    try:
        model = get_model(str(file_path))  # parser Robot, sans execution ni import.
        if getattr(model, "errors", []): add(errors, "ROBOT_PARSE_ERROR", label, "Syntaxe Robot invalide"); return {}, []
    except Exception: add(errors, "ROBOT_PARSE_ERROR", label, "Syntaxe Robot invalide"); return {}, []
    try: lines = file_path.read_text(encoding="utf-8").splitlines()
    except UnicodeDecodeError:
        add(errors, "RESOURCE_ENCODING_INVALID", label, "Ressource Robot non UTF-8"); return {}, []
    section, keywords, imports, current_name = "", {}, [], None
    for raw in lines:
        stripped = raw.strip()
        if stripped.startswith("***") and stripped.endswith("***"): section, current_name = stripped.strip("*").strip().casefold(), None; continue
        if not stripped or stripped.startswith("#"): continue
        values = split(raw)
        if not values: continue
        if section == "settings":
            if values[0] == "Resource":
                if len(values) != 2 or VARIABLE.search(values[1]): add(errors, "IMPORT_INVALID", label, "Import Resource invalide")
                else: imports.append(values[1])
            elif values[0] == "Library" and (len(values) != 2 or values[1] not in ALLOWED_LIBRARIES): add(errors, "LIBRARY_NOT_ALLOWED", label, "Bibliotheque Robot non autorisee")
            elif values[0] == "Variables": add(errors, "IMPORT_NOT_ALLOWED", label, "Import Variables non autorise")
        elif section == "keywords":
            if not raw[:1].isspace(): current_name = values[0]; keywords[norm(current_name)] = (current_name, [])
            elif current_name and values[0] == "[Arguments]":
                args = keywords[norm(current_name)][1]
                for argument in values[1:]:
                    match = re.fullmatch(r"\$\{([^{}=]+)\}", argument)
                    if not match: add(errors, "KEYWORD_SIGNATURE_UNSUPPORTED", label + "." + current_name, "Arguments optionnels ou variadiques interdits")
                    else: args.append(match.group(1))
    return keywords, imports

def main():
    try: manifest = json.loads(sys.stdin.buffer.read(131072))
    except Exception:
        print(json.dumps({"valid":False,"resources":[],"keywords":[],"errors":[{"code":"MANIFEST_INVALID","path":"manifest","message":"Manifeste JSON invalide"}]})); return
    errors, resources, definitions, visited, visiting = [], [], {}, set(), set()
    def visit(relative, depth):
        if depth > MAX_IMPORT_DEPTH: add(errors, "IMPORT_DEPTH_EXCEEDED", str(relative), "Profondeur d'import excessive"); return
        if relative in visiting: add(errors, "IMPORT_CYCLE", str(relative), "Cycle d'import Robot detecte"); return
        if relative in visited: return
        if len(visited) >= MAX_FILES: add(errors, "RESOURCE_LIMIT_EXCEEDED", str(relative), "Trop de ressources importees"); return
        visited.add(relative); visiting.add(relative); safe = safe_relative(relative)
        if not safe: add(errors, "RESOURCE_PATH_FORBIDDEN", str(relative), "Chemin relatif interdit"); visiting.discard(relative); return
        file_path = resolve(safe, errors, str(relative))
        if not file_path: visiting.discard(relative); return
        keywords, imports = parse_file(file_path, errors, str(relative))
        resources.append({"relativePath":str(relative), "sha256":hashlib.sha256(file_path.read_bytes()).hexdigest()})
        for key, value in keywords.items():
            if key in definitions: add(errors, "KEYWORD_AMBIGUOUS", value[0], "Mot-cle defini par plusieurs ressources")
            else: definitions[key] = value
        for imported in sorted(imports):
            imported_path = safe_relative(str((Path(relative).parent / imported).as_posix()))
            if not imported_path: add(errors, "IMPORT_PATH_FORBIDDEN", str(relative), "Import transitif interdit")
            else: visit(imported_path.as_posix(), depth + 1)
        visiting.discard(relative)
    for item in sorted({entry.get("relativePath", "") for entry in manifest.get("resources", [])}): visit(item, 0)
    output_keywords = []
    for expected in sorted(manifest.get("keywords", []), key=lambda item: norm(item.get("name", ""))):
        name, found = expected.get("name", ""), definitions.get(norm(expected.get("name", "")))
        expected_args, actual_args = [x.get("name", "") for x in expected.get("arguments") or []], found[1] if found else []
        if not found: add(errors, "KEYWORD_NOT_FOUND", name, "Mot-cle absent des ressources certifiees")
        elif [norm(arg) for arg in actual_args] != [norm(arg) for arg in expected_args]: add(errors, "KEYWORD_SIGNATURE_MISMATCH", name, "Signature d'arguments incompatible")
        output_keywords.append({"name":name, "found":bool(found), "arguments":actual_args})
    errors.sort(key=lambda item:(item["code"],item["path"],item["message"])); resources.sort(key=lambda item:item["relativePath"])
    print(json.dumps({"valid":not errors,"resources":resources,"keywords":output_keywords,"errors":errors}, sort_keys=True, separators=(",",":")))
if __name__ == "__main__": main()
