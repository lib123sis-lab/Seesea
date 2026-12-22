"""Validate readings in the unified DB. Fit word frequency on a disjoint corpus slice.
The exported table is experimental. Never merge optional words into active packs here.
"""
import collections
import json
import math
from pathlib import Path
import re
import sqlite3
import sys
from unified_training import ASSETS

def recover(word, reading, by_char):
    """Require a unique, complete path licensed by each character."""
    if "'" in reading or not len(word) <= len(reading) <= 6 * len(word):
        return None
    states = {0: ()}
    for char in word:
        following = {}
        for offset, path in states.items():
            for syllable in by_char.get(char, ()):
                if reading.startswith(syllable, offset):
                    end = offset + len(syllable)
                    following[end] = None if path is None or end in following else path + (syllable,)
        if not following:
            return None
        states = following
    result = states.get(len(reading))
    return "'".join(result) if result else None


def reading_fixes():
    result = {}
    for row in Path(__file__).with_name("reading_fixes.tsv").read_text(encoding="utf8").splitlines():
        word, original, normalized = row.split("\t")
        if ((word, original) in result or len(normalized.split("'")) != len(word)
                or not re.fullmatch("[a-z]+(?:'[a-z]+)*", normalized)):
            raise ValueError(row)
        result[word, original] = normalized
    return result


def readings(db, out):
    exceptions = reading_fixes()
    syllables = {}
    for row in (ASSETS/'pinyin/syllable-chars.tsv').read_text(encoding='utf8').splitlines():
        if row and not row.startswith('#'):
            key, chars = row.split('\t')[:2]
            syllables[key] = set(chars)
    by_char = collections.defaultdict(set)
    for syllable, chars in syllables.items():
        for char in chars:
            by_char[char].add(syllable)
    vocab = set()
    groups = collections.defaultdict(list)
    tallies = collections.Counter()
    recovered = 0
    with (out/'review.tsv').open('w',encoding='utf8') as review, (out/'recovered.tsv').open('w',encoding='utf8') as fixes:
        for word, reading, base in db.execute(
            "SELECT word,pinyin,max(source NOT LIKE 'optional/%') FROM reading GROUP BY word,pinyin"):
            if "'" not in reading and len(word) > 1 and re.fullmatch('[一-鿿]+', word):
                normalized = exceptions.get((word, reading)) or recover(word, reading, by_char)
                if normalized:
                    print(word, reading, normalized, sep='\t', file=fixes)
                    reading = normalized
                    recovered += 1
            parts = reading.split("'")
            # Punctuation has no spoken syllable. Keep the original spelling in the index.
            han = re.sub(r"[·・：:—–\-（）()《》“”‘’，。、…\s]", "", word)
            if han != word and re.fullmatch('[一-鿿]+', han):
                reason = ('punctuated' if len(parts) == len(han)
                          and all(ch in syllables.get(part, ()) for ch, part in zip(han, parts))
                          else 'punctuation_review')
            elif not re.fullmatch('[一-鿿]+',word): reason='mixed'
            elif len(parts)!=len(word): reason='boundaries'
            elif any(p not in syllables for p in parts): reason='syllable'
            elif any(ch not in syllables[p] for ch,p in zip(word,parts)): reason='unconfirmed'
            else: reason='aligned'
            tallies[reason]+=1
            if reason not in ('aligned', 'punctuated'):
                print(word,reading,reason,sep='\t',file=review)
            elif reason == 'aligned' and 2<=len(word)<=6 and base:
                vocab.add(word)
                groups[reading].append(word)
    print("recovered", recovered, flush=True)
    return vocab, {k: sorted(set(v)) for k, v in groups.items()}, tallies

def count(corpus,vocab,start,mb):
    counts = collections.Counter()
    with corpus.open('rb') as f:
        f.seek(start*1048576)
        if start: f.readline()
        while f.tell() < (start+mb)*1048576:
            line=f.readline()
            if not line: break
            for seq in re.findall('[一-鿿]+',json.loads(line)['completion']):
                i=0
                while i<len(seq):
                    end=min(i+6,len(seq))
                    while end>i+1 and seq[i:end] not in vocab: end-=1
                    if end>i+1: counts[seq[i:end]]+=1
                    i=end
    return counts

def main(root,corpus,out):
    out.mkdir(exist_ok=False,parents=True)
    with sqlite3.connect((root/'words.db').resolve().as_uri()+'?mode=ro',uri=True) as db:
        vocab,groups,tallies=readings(db,out)
    print(dict(tallies),len(vocab),flush=True)
    train=count(corpus,vocab,0,64)
    held=count(corpus,vocab,340,16)
    original={}
    for row in (ASSETS/'lexicon/readings.tsv').read_text(encoding='utf8').splitlines():
        word,_,_,_,freq=row.split('\t')
        original[word]=int(freq)
    def score(word):
        return math.log1p(original.get(word,0)) + 0.6*math.log1p(train[word])
    variants=collections.Counter(word for words in groups.values() for word in words)
    total=before=after=0
    with (out/'calibration.tsv').open('w',encoding='utf8') as f:
        for reading,words in groups.items():
            if len(words)<2 or any(variants[w]>1 for w in words): continue
            for word in words:
                print(reading,word,train[word],round(score(word),5),sep='\t',file=f)
            # Compare only groups with an existing prior. Never score ambiguous heteronyms twice.
            if not any(original.get(w,0) for w in words): continue
            first=max(words,key=lambda w:original.get(w,0))
            best=max(words,key=score)
            total+=sum(held[w] for w in words)
            before+=held[first]
            after+=held[best]
    print(dict(heldout=total,prior=before,calibrated=after))
if __name__=='__main__':
    main(*map(Path,sys.argv[1:]))
