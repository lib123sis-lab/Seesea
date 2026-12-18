#!/usr/bin/env python3
"""Build a historical/contemporary selection; periods do not imply first-use years."""
import argparse,csv,json,re,unicodedata
from pathlib import Path

def prepare(historical,current,out):
    selected={};records=[]
    for row in csv.DictReader(historical.read_text(encoding='utf-8-sig').splitlines(),delimiter='\t'):
        assert row['source_url'].startswith('https://') and int(row['period_start'])<=int(row['period_end'])
        records.append({'word':row['word'],'pinyin':row['pinyin'],'period_start':row['period_start'],
                        'period_end':row['period_end'],'source':row['source_url'],'note':row['evidence_note'],
                        'review_basis':row.get('review_basis','source-text-reviewed')})
    for line in current.read_text(encoding='utf-8').splitlines():
        if not line.strip() or line.startswith('#'):continue
        year,word,pinyin=line.split('\t')
        records.append({'word':word,'pinyin':pinyin,'period_start':year,'period_end':year,
                        'source':'Existing and expanded 1920-2026 curated list; year is an approximate era label, not a first-use date',
                        'note':'Year is the source/reporting period, not first occurrence.'})
    for row in records:
        word=unicodedata.normalize('NFC',row['word'].strip());pinyin="'".join(row['pinyin'].split())
        assert re.fullmatch('[\u3400-\u9fff]+',word) and re.fullmatch("[a-z]+(?:'[a-z]+)*",pinyin)
        assert len(word)==len(pinyin.split("'"))
        selected.setdefault((word,pinyin),[]).append(row)
    out.mkdir(parents=True,exist_ok=True)
    (out/'hotwords-cn.txt').write_text(''.join(f'{word} {pinyin} 0\n' for word,pinyin in sorted(selected)),encoding='utf-8',newline='\n')
    (out/'source-records.json').write_text(json.dumps([{'word':word,'pinyin':pinyin,'evidence':selected[(word,pinyin)]} for word,pinyin in sorted(selected)],ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    history=[r for r in records if not r['source'].startswith('Existing ')]
    report={'historicalIncluded':len(history),
            'historicalSourceVerified':sum(r['review_basis']=='source-text-reviewed' for r in history),
            'historicalUserApproved':sum(r['review_basis']=='user-approved-source-not-independently-verified' for r in history),
            'inputRecords':len(records),'nativeEntries':len(selected),'duplicateKeys':len(records)-len(selected),
            'nativeScore':0,'systematicAnnualCoverage':False,'scope':'Historical and contemporary sourced selection; broad era ranges retained, not first-use dates.'}
    (out/'report.json').write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    return report

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--historical',type=Path,required=True)
    p.add_argument('--current',type=Path,required=True);p.add_argument('--out',type=Path,required=True)
    a=p.parse_args();print(json.dumps(prepare(a.historical,a.current,a.out),ensure_ascii=False))
