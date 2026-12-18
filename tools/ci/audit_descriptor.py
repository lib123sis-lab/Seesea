"""Validate the native asset hierarchy before accepting a locally built APK."""
import hashlib
import re


def validate_descriptor(document):
    files, links = document.get('files'), document.get('symlinks', {})
    if not isinstance(files, dict) or not isinstance(links, dict) or set(files) & set(links):
        raise ValueError('Invalid or colliding descriptor maps')
    for key, value in {**files, **links}.items():
        if (not isinstance(key, str) or not key or '\\' in key or ':' in key
                or any(part in ('', '.', '..') for part in key.split('/'))
                or any(ord(c) < 32 or ord(c) == 127 for c in key)):
            raise ValueError('Descriptor paths must be canonical relative POSIX paths')
        if not isinstance(value, str):
            raise ValueError('Invalid descriptor value')
        parent = key.rpartition('/')[0]
        while parent:
            if files.get(parent) != '':
                raise ValueError('Descriptor parent is missing or is a file')
            parent = parent.rpartition('/')[0]
    if any(value and not re.fullmatch('[a-f0-9]{64}', value) for value in files.values()):
        raise ValueError('Invalid asset digest')
    digest = hashlib.sha256(', '.join(k + v for k, v in sorted({**files, **links}.items())).encode('utf-8')).hexdigest()
    if document.get('sha256') != digest:
        raise ValueError('Descriptor semantic digest mismatch')
    return sum(bool(value) for value in files.values())
