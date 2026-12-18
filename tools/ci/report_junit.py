#!/usr/bin/env python3
"""Expose actual Gradle JVM results in the job log even when artifact storage is unavailable."""
import json
from pathlib import Path
import sys
import xml.etree.ElementTree as ET


def main():
    folder = Path(sys.argv[1])
    files = sorted(folder.glob('TEST-*.xml'))
    if not files:
        raise SystemExit('No actual JUnit XML results found')
    rows = []
    for file in files:
        suite = ET.parse(file).getroot()
        row = {'suite': suite.attrib['name']}
        row.update({key: int(suite.attrib.get(key, 0)) for key in ('tests', 'failures', 'errors', 'skipped')})
        rows.append(row)
    totals = {key: sum(row[key] for row in rows) for key in ('tests', 'failures', 'errors', 'skipped')}
    print('PENGUIN_JVM_TEST_SUMMARY ' + json.dumps({'platform': sys.platform, 'totals': totals, 'suites': rows}, ensure_ascii=False))
    if totals['failures'] or totals['errors']:
        raise SystemExit('Actual JVM test failures recorded')
    if sys.platform.startswith('linux'):
        links = [row for row in rows if row['suite'].endswith('.BackupCatalogSymlinkTest')]
        if len(links) != 1 or links[0]['tests'] != 2 or links[0]['skipped']:
            raise SystemExit('Linux backup symlink tests were not both executed')


if __name__ == '__main__':
    main()
