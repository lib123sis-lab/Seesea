#!/usr/bin/env python3
"""Review changes to Android preference storage. Run from any directory.

The JSON is a review ledger, not a generated allow-list. Add a reviewed entry
by hand after checking both backup and restore. Run --self-test for examples.
This lexical check complements the Android round-trip tests. A dynamic key
expression is reviewed at the call site together with its declared constants.
"""
from collections import defaultdict
from pathlib import Path
import argparse
import json
import re
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1] / "app/src/main/java"
LEDGER = HERE / "backup-preferences.json"
PREFIX = "org/fcitx/fcitx5/android/"
GROUPS = {"portable", "compatibility", "local", "adapter"}
# Skip comments without losing // or /* in strings. Keep literals as one token.
TOKEN = re.compile(r'//[^\n]*|/\*.*?\*/|""".*?"""|"(?:\\.|[^"\\])*"|'
                   r"'(?:\\.|[^'\\])*'|\w+|::|[^\s]", re.S)
MARKER = re.compile(r'Preferences?|preference|DataStore|[pP]refs|[eE]dit\(|'
                    r'\b(?:put|get)(?:Boolean|Int|Long|Float|String|StringSet)\b|'
                    r'File\s*\(|FileOutputStream|openFileOutput|write(?:Text|Bytes)|'
                    r'AtomicFile|databaseBuilder|SQLiteOpenHelper|@Entity|@Dao|'
                    r'openOrCreateDatabase|appendText|appendBytes|outputStream|bufferedWriter|'
                    r'[sS](?:et|ave)\w*Config|setEnabledIme|[pP]ersist|registerProvider')
MANAGED = {"switch": (1,), "int": (1,), "enumList": (1,), "list": (1,),
           "twinInt": (2, 5), "themePreference": (1,), "string": (0,),
           "bool": (0,), "float": (0,), "stringLike": (0,)}
PROVIDER = {"ManagedPreferenceCategory", "ManagedPreferenceProvider",
            "ManagedPreferenceInternal", "ManagedPreference"}
MANAGED_TYPES = {"PString", "PInt", "PFloat", "PBool", "PStringLike", "ManagedThemePreference"}
STORES = {"getSharedPreferences", "getDefaultSharedPreferences", "getPreferences",
          "preferencesDataStore", "dataStore", "databaseBuilder", "openOrCreateDatabase"}
FORMATS = {"Boolean", "Float", "String", "Int", "Long", "StringSet", "Double"}
WRITES = {"put" + x for x in FORMATS}
READS = {"get" + x for x in FORMATS}
FILE_API = {"AtomicFile", "openFileOutput", "FileOutputStream", "writeText",
            "writeBytes", "appendText", "appendBytes", "outputStream", "bufferedWriter"}
CONFIG = {"setImConfig", "setGlobalConfig", "setAddonConfig", "setAddonSubConfig",
          "savePunctuationConfig", "setEnabledIme"}
IDENT = re.compile(r'^[A-Za-z_]\w*$')


def tokens(source):
    return [m[0] for m in TOKEN.finditer(source) if not m[0].startswith(("//", "/*"))]


def arguments(t, start):
    depth = 0
    first = start
    for i in range(start, len(t)):
        if depth == 0 and t[i] in {",", ")"}:
            yield t[first:i]
            if t[i] == ")":
                break
            first = i + 1
        elif t[i] in {"(", "[", "{"}:
            depth += 1
        elif t[i] in {")", "]", "}"}:
            depth -= 1


def scan(sources):
    # Resolve constants at use sites, including Kotlin objects in differently named files.
    constants = defaultdict(set)
    records = {}
    for name, source in sources.items():
        if not MARKER.search(source) and not re.search(r'\b(?:val|String)\s+\w+\s*=\s*"', source):
            continue
        t = tokens(source)
        names = {Path(name).stem}
        names.update(t[i+1] for i, word in enumerate(t[:-1]) if word in {"class", "object"})
        local = {}
        for i, word in enumerate(t[:-3]):
            if word not in {"val", "var", "String"}:
                continue
            j = i + (4 if t[i+2:i+4] == [":", "String"] else 2)
            if j+1 < len(t) and t[j] == "=" and t[j+1].startswith('"'):
                key, value = t[i+1], t[j+1]
                local[key] = value
                for owner in names:
                    constants[owner + "." + key].add(value)
                constants[key].add(value)
        if MARKER.search(source):
            records[name] = t, local

    found = defaultdict(set)
    for name, (t, local) in records.items():
        provider = bool(PROVIDER.intersection(t) - {"ManagedPreference"})
        prefs = bool(STORES.intersection(t)) or any(
            "prefs" in w.lower() or "preferences" in w.lower() for w in t if IDENT.match(w))

        def expr(arg):
            raw = "".join(arg)
            if raw in local:
                return raw + "=" + local[raw]
            values = constants.get(raw)
            if values and len(values) == 1 and (raw.isupper() or "." in raw):
                return raw + "=" + next(iter(values))
            return raw

        def add(kind, arg):
            found[name].add(kind + (":" + expr(arg) if arg else ""))

        for i, method in enumerate(t[:-1]):
            prior = t[i-1] if i else ""
            if method in {"SharedPreferences", "DataStore", "PreferenceDataStore",
                          "SQLiteOpenHelper", "Entity", "Dao", "PreferencesDataStoreFactory"}:
                add("type", [method])
            if method == "key" and t[i+1] == "=" and i+2 < len(t) and t[i+2].startswith('"') and prefs:
                add("ui-key", t[i+2:i+3])
            # Key lists and enum-backed dynamic writes otherwise only show up as "tool.key".
            if prefs and t[i+1] == "(" and i+2 < len(t) and t[i+2].startswith('"'):
                if method.isupper() or (method in {"listOf", "setOf"} and i >= 2 and
                                        t[i-2].lower().endswith(("keys", "prefs", "settings"))):
                    for arg in arguments(t, i+2):
                        if arg and arg[0].startswith('"'):
                            add("key." + method, arg)
            if method == "registerProvider" and t[i+1] == "{":
                add("provider", t[i+2:i+3])
            if method == "register" and prior == "." and provider and i >= 4 and t[i-3:i] == ["(", ")", "."]:
                add("category", [t[i-4]])
            if t[i+1] == "<" and (method in MANAGED or method in MANAGED_TYPES):
                # Kotlin allows either inferred or explicit type arguments, e.g. enumList<Mode>(...).
                end = next((j for j in range(i+2, len(t)) if t[j] == "("), None)
                if end is None or t[end-1] != ">":
                    continue
                i = end - 1
            if t[i+1] != "(" or prior in {"fun", "class"} or (
                    prior == ">" and (method in MANAGED or method == "registerProvider")):
                continue
            if method in STORES:
                args = list(arguments(t, i+2))
                key = args[0] if method == "getSharedPreferences" and args else []
                if method in {"preferencesDataStore", "dataStore", "databaseBuilder", "openOrCreateDatabase"}:
                    key = next((arg for arg in args if any(s.startswith('"') for s in arg)), [])
                add("store." + method, key)
            elif (provider and method in MANAGED) or method in MANAGED_TYPES:
                args = list(arguments(t, i+2))
                for index in MANAGED.get(method, (1,)):
                    key = "secondaryKey" if index == 5 else "key"
                    arg = next((a[2:] for a in args if a[:2] == [key, "="]),
                               args[index] if index < len(args) else [])
                    add("managed." + method, arg)
            elif method in WRITES or method.endswith("PreferencesKey") or method.startswith("persist") and prefs:
                add("write." + method, next(arguments(t, i+2), []))
            elif method in READS and (prefs or method != "getString"):
                arg = next(arguments(t, i+2), [])
                if arg and "R" not in arg and not arg[0].isdigit() and "string" not in arg and (
                        prefs or arg[0].startswith('"') or arg[-1].isupper()):
                    add("read." + method, arg)
            elif method in {"remove", "contains"} and prefs:
                arg = next(arguments(t, i+2), [])
                if arg and (arg[0].startswith('"') or arg[-1].isupper()):
                    add("key." + method, arg)
            elif method in FILE_API:
                # Never inventory data passed to writeText, only its storage target.
                arg = next(arguments(t, i+2), []) if method in {"openFileOutput", "AtomicFile", "FileOutputStream"} else []
                add("file." + method, arg)
            elif method == "File" and (prefs or "filesDir" in t or "getExternalFilesDir" in t):
                args = list(arguments(t, i+2))
                if args and any(s.startswith('"') for s in args[-1]):
                    add("file", args[-1])
            elif method == "registerProvider":
                arg = next(arguments(t, i+2), [])
                add("provider", arg[1:] if arg[:1] == ["::"] else arg)
            elif method in CONFIG:
                add("native", [method])
            elif method == "edit" and prefs:
                add("editor", [])
    return dict(found)


def differences(actual, ledger):
    if ledger.get("version") != 1:
        raise ValueError("Unsupported preference ledger")
    reviewed = {}
    for path, groups in ledger["files"].items():
        reviewed[path] = set()
        for group, entries in groups.items():
            if group not in GROUPS or not isinstance(entries, list) or not entries:
                raise ValueError(f"{path}: invalid review group {group}")
            for entry in entries:
                if entry in reviewed[path]:
                    raise ValueError(f"{path}: duplicate review for {entry}")
                reviewed[path].add(entry)
    for path in sorted(actual.keys() | reviewed.keys()):
        seen, expected = actual.get(path, set()), reviewed.get(path, set())
        for key in sorted(seen - expected):
            yield f"+ {path}  {key}"
        for key in sorted(expected - seen):
            yield f"- {path}  {key}"


def self_test():
    filename = "Test.kt"
    sample = '''object Opt : ManagedPreferenceCategory() {
      const val KEY = "tone"
      val setting = switch(R.string.title, "sound", false)
      val prefs = app.getSharedPreferences("known", 0)
      fun save() = prefs.edit().putString(KEY, "a").apply()
    }'''
    initial = scan({filename: sample})
    ledger = {"version": 1, "files": {filename: {"portable": sorted(initial[filename])}}}
    if list(differences(scan({filename: sample + '// putBoolean("skip", true)'}), ledger)):
        raise AssertionError("comments changed coverage")
    for changed in [sample + 'prefs.edit { putBoolean("new", true) }',
                    sample + 'prefs.getBoolean("another", false)',
                    sample + 'app.getSharedPreferences("new", 0)',
                    sample.replace('"tone"', '"renamed"'),
                    sample.replace('"sound"', '"new_setting"'),
                    sample + 'val x = bool("fresh", false)',
                    sample + 'val x = enumList<Mode>(title, "fresh", Mode.DEFAULT)',
                    sample + 'val x = registerProvider(::OtherPrefs)',
                    sample + 'val x = booleanPreferencesKey("fresh")',
                    sample + 'val x = twinInt(title, label, "one", 0, label, "two", 0)',
                    sample + 'val f = AtomicFile(path)',
                    sample.replace('putString', 'putInt')]:
        if not list(differences(scan({filename: changed}), ledger)):
            raise AssertionError("missed change: " + changed)
    print("Preference review gate self-test passed")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test", action="store_true")
    if parser.parse_args().self_test:
        self_test()
        return 0
    sources = {p.relative_to(ROOT).as_posix().removeprefix(PREFIX): p.read_text(encoding="utf-8-sig")
               for p in ROOT.rglob("*") if p.suffix in {".kt", ".java"}}
    actual = scan(sources)
    ledger = json.loads(LEDGER.read_text(encoding="utf-8"))
    problems = list(differences(actual, ledger))
    if problems:
        print("Preference coverage changed. Review export, validation and restore before editing", LEDGER.name)
        print("\n".join(problems))
        return 1
    print(f"Reviewed {sum(map(len, actual.values()))} persistence records in {len(actual)} files")
    return 0


if __name__ == "__main__":
    sys.exit(main())
