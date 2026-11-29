#!/usr/bin/env python3
"""Select a release only when both version fields advance past the latest published tag."""
import re
import subprocess
import sys

from version import parse_version, version


def is_new_release(candidate, published):
    name, code = candidate
    latest_name, latest_code = published
    parts = tuple(map(int, name.split('.')))
    latest_parts = tuple(map(int, latest_name.split('.')))
    if candidate == published or (parts < latest_parts and code < latest_code):
        return False
    if parts <= latest_parts or code <= latest_code:
        raise ValueError('Both VERSION_NAME and VERSION_CODE must advance together')
    return True


def main():
    latest = sys.argv[1]
    if not re.fullmatch(r'v\d+\.\d+\.\d+', latest):
        raise SystemExit(f'Unexpected latest release tag: {latest!r}')
    published = parse_version(subprocess.check_output(
        ['git', 'show', f'refs/tags/{latest}:version.properties'], text=True))
    if latest != 'v' + published[0]:
        raise SystemExit(f'Published tag {latest} does not match its source version')
    candidate = version()
    if is_new_release(candidate, published):
        print(f'version={candidate[0]}\ntag=v{candidate[0]}')


if __name__ == '__main__':
    main()
