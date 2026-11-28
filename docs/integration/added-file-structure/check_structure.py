#!/usr/bin/env python3
"""Source-only audit; does not compile Kotlin or start a JVM."""
import argparse
import collections
import json
from pathlib import Path
import re
import subprocess


def run_git(root, *args):
    return subprocess.check_output(['git', '-C', str(root), *args], text=True)


def source_body(text):
    """Conservation excludes only package/import lines and insignificant whitespace."""
    return re.sub(r'\s+', ' ', re.sub(r'^(?:package|import) [^\n]*\n?', '', text, flags=re.M)).strip()


def declarations(text):
    return collections.Counter(re.findall(
        r'^(?:(?:internal|public|private|data|sealed|abstract|open|inline|value|enum|annotation|expect|actual) +)*'
        r'(?:class|interface|object|typealias) +(\w+)', text, re.M))


def main():
    args = argparse.ArgumentParser()
    args.add_argument('root', type=Path)
    args.add_argument('--evidence', type=Path, default=Path(__file__).parent)
    opts = args.parse_args()
    root = opts.root.resolve()
    data = json.loads((opts.evidence/'relocations.json').read_text())
    base = data['base']
    base_paths = run_git(root, 'ls-tree', '-r', '--name-only', base).splitlines()
    added = run_git(root, 'diff', '--name-only', '--diff-filter=A', base+'^1', base).splitlines()
    errors = []
    relevant_dirs = set()
    body_checks = 0
    unchanged_evidence = []
    old_declarations = collections.Counter()
    new_declarations = collections.Counter()
    old_tests = 0
    new_tests = 0
    for old in base_paths:
        if not old.endswith('.kt'):
            continue
        before = run_git(root, 'show', base+':'+old)
        new = data['files'].get(old, old)
        current = root/new
        if not current.is_file():
            errors.append('Missing original Kotlin source: '+old)
            continue
        # All Kotlin source bodies, not merely relocated files, must remain represented.
        if source_body(before) not in source_body(current.read_text()):
            errors.append('Source body changed/omitted: '+old)
        body_checks += 1
        old_declarations.update(declarations(before))
        if '/src/test/' in old:
            old_tests += len(re.findall(r'@(?:Test|ParameterizedTest|RepeatedTest|TestFactory)\b', before))
    for current in root.rglob('*.kt'):
        text = current.read_text()
        new_declarations.update(declarations(text))
        if '/src/test/' in str(current):
            new_tests += len(re.findall(r'@(?:Test|ParameterizedTest|RepeatedTest|TestFactory)\b', text))
    if old_declarations != new_declarations:
        errors.append('Kotlin class/interface/object/typealias counts changed')
    if old_tests != new_tests:
        errors.append('Test annotation counts changed')
    for old in added:
        new = data['files'].get(old, old)
        path = root/new
        if not path.is_file():
            errors.append('Added file not accounted for: '+old)
            continue
        parent = path.parent
        while parent != root:
            relevant_dirs.add(parent)
            parent = parent.parent
        if not old.endswith('.kt'):
            before = run_git(root, 'show', base+':'+old)
            if path.read_text() != before:
                errors.append('Historical evidence changed: '+old)
            else:
                unchanged_evidence.append(old)
    fanout = {}
    for parent in sorted(relevant_dirs):
        entries = [p.name for p in parent.iterdir() if p.name != '.git']
        fanout[str(parent.relative_to(root))] = len(entries)
        if len(entries) > 9:
            errors.append(f'Fanout {len(entries)} > 9: {parent.relative_to(root)}')
    mapped_packages = set()
    for old,new in data['files'].items():
        current = root/new
        if not new.endswith('.kt'):
            continue
        text = current.read_text()
        package = re.search(r'^package (\S+)', text, re.M).group(1)
        expected = str(Path(new.split('/kotlin/')[1]).parent).replace('/', '.')
        if package != expected:
            errors.append('Package/path mismatch: '+new)
        mapped_packages.add(package)
    for current in root.rglob('*.kt'):
        text = current.read_text()
        for old,new in data['symbols'].items():
            if old != new and re.search(r'(?<![\w.])'+re.escape(old)+r'(?!\w)', text):
                errors.append('Stale symbol '+old+' in '+str(current.relative_to(root)))
    result = {
        'base': base, 'root': str(root), 'added_files_accounted_for': len(added),
        'kotlin_original_bodies_retained': body_checks,
        'kotlin_declared_types_before': sum(old_declarations.values()),
        'kotlin_declared_types_after': sum(new_declarations.values()),
        'test_annotations_before': old_tests, 'test_annotations_after': new_tests,
        'relocations_or_consolidations': len(data['files']),
        'historical_evidence_unchanged': unchanged_evidence,
        'relevant_directory_fanout': fanout, 'errors': errors,
        'jvm_validation': 'Deferred: no JVM/Gradle/build/profiler run authorized while parent owns resources.',
    }
    (opts.evidence/'static-validation.json').write_text(json.dumps(result,indent=2)+'\n')
    print(json.dumps({k:v for k,v in result.items() if k not in ['relevant_directory_fanout','historical_evidence_unchanged']},indent=2))
    return bool(errors)

if __name__ == '__main__':
    raise SystemExit(main())
