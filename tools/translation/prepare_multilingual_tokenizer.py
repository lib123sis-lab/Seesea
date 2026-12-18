#!/usr/bin/env python3
"""Rebuild fixed SMaLL-100 BPE resources and original SentencePiece golden IDs.

Development dependencies only: sentencepiece==0.2.1, protobuf==6.33.0.
No networking. Input is the fixed, verified upstream resource directory.
"""
import argparse
import base64
import hashlib
import json
from pathlib import Path
import sentencepiece as sp
from sentencepiece import sentencepiece_model_pb2 as pb

parser = argparse.ArgumentParser()
parser.add_argument('--resources', type=Path, required=True)
parser.add_argument('--output', type=Path, required=True)
parser.add_argument('--goldens', type=Path, required=True)
args = parser.parse_args()
pins = {
    'sentencepiece.bpe.model': 'd8f7c76ed2a5e0822be39f0a4f95a55eb19c78f4593ce609e2edbc2aea4d380a',
    'vocab.json': 'b6e77e474aeea8f441363aca7614317c06381f3eacfe10fb9856d5081d1074cc',
    'lang_tokens.json': 'c638e65941c57577fff6321d5be72b2b25afc39fde7d6a48adecd2e44b504ddf',
}
for name, pin in pins.items():
    assert hashlib.sha256((args.resources / name).read_bytes()).hexdigest() == pin, name
model = pb.ModelProto()
model.ParseFromString((args.resources / 'sentencepiece.bpe.model').read_bytes())
assert model.trainer_spec.model_type == pb.TrainerSpec.BPE and not model.trainer_spec.byte_fallback
n = model.normalizer_spec
assert n.name == 'nmt_nfkc' and n.add_dummy_prefix and n.remove_extra_whitespaces and n.escape_whitespaces
vocab = json.loads((args.resources / 'vocab.json').read_text(encoding='utf-8'))
languages = json.loads((args.resources / 'lang_tokens.json').read_text())['lang_to_id']
scores = {p.piece: float(p.score) for p in model.pieces if p.type == pb.ModelProto.SentencePiece.NORMAL}
assert sorted(vocab.values()) == list(range(128004)) and vocab['</s>'] == 2 and vocab['<unk>'] == 3
by_id = {index: piece for piece, index in vocab.items()}
by_id.update({index: '__' + language + '__' for language, index in languages.items()})
assert not any(any(c in '\t\r\n' for c in piece) for piece in by_id.values())
args.output.mkdir(parents=True, exist_ok=True)
tsv = ''.join(by_id.get(index, '<reserved_' + str(index) + '>') + '\t' +
              (repr(scores[by_id[index]]) if index in by_id and by_id[index] in scores else 'NaN') + '\n'
              for index in range(128112))
# Some original BPE intermediate merge pieces have no decoder-vocabulary ID.
# They MUST remain in the merge graph, without shifting any decoder IDs.
extra = sorted(piece for piece in scores if piece not in vocab)
assert not any(any(c in '\t\r\n' for c in piece) for piece in extra)
tsv += ''.join(piece + '\t' + repr(scores[piece]) + '\n' for piece in extra)
(args.output / 'tokenizer.tsv').write_text(tsv, encoding='utf-8', newline='\n')
(args.output / 'normalizer.bin').write_bytes(n.precompiled_charsmap)
samples = [
    '', ' ', '谢谢。', '车站在哪里？', '车站 在 哪里？', '火车明天早上出发。', '请不要删除这个文件。',
    '请 不要 删除 这个 文件。', '会议下午三点开始。', '南京市长江大桥', '研究生命起源',
    'ＡＢＣ１２３，中文。', '中文ABC  xyz\t１２３😊', '你好\n世界', '洛克王国：世界', '战双帕弥什',
    'ありがとうございます。', '駅はどこですか。', '電車は明日の朝出発します。', 'このファイルを削除しないでください。',
    'お茶を一杯ください。', '日本語とEnglish', 'こんにちは\n世界', '東京２０２６',
    'Merci.', 'Où est la gare ?', 'Le train part demain matin.', 'Ne supprimez pas ce fichier.',
    'Je voudrais une tasse de thé.', 'français Noël élève', 'Ça coûte 12,50 €.', 'Paris 2026',
    'Danke.', 'Wo ist der Bahnhof?', 'Der Zug fährt morgen früh ab.', 'Bitte löschen Sie diese Datei nicht.',
    'Ich möchte eine Tasse Tee.', 'ÄÖÜ äöü ß', 'Grüße\nWelt', 'Berlin 2026',
    'Спасибо.', 'Где находится вокзал?', 'Поезд отправляется завтра утром.', 'Не удаляйте этот файл.',
    'Я хочу чашку чая.', 'Привет\nмир', 'Москва 2026', 'цена 12,50',
    '감사합니다.', '기차역은 어디에 있나요?', '기차는 내일 아침에 출발합니다.', '이 파일을 삭제하지 마세요.',
    '차 한 잔 주세요.', '안녕하세요\n세계', '서울 2026', '한국어와English',
    'Hello world.', 'Where is the station?', 'Do not delete this file.', 'I would like a cup of tea.',
    'English-日本語-中文', '👨‍👩‍👧‍👦 🐧 😊', '𠀀生僻字', 'a\u200bb\u00a0c',
    'https://example.com/a?b=12', '<s> <pad> <unk>', 'hello   world\r\n', 'e\u0301 é',
]
reference = sp.SentencePieceProcessor(model_file=str(args.resources / 'sentencepiece.bpe.model'))
args.goldens.parent.mkdir(parents=True, exist_ok=True)
args.goldens.write_text(''.join(base64.b64encode(sample.encode()).decode() + '\t' +
    ','.join(str(vocab.get(piece, 3)) for piece in reference.encode_as_pieces(sample)) +
    (',' if reference.encode_as_pieces(sample) else '') + '2\n' for sample in samples), encoding='ascii', newline='\n')
metadata = {'sourcePins': pins, 'sourceModel': 'BPE', 'sourcePieces': len(model.pieces),
    'decoderVocabularyRows': 128112, 'sourceOnlyMergeRows': len(extra),
    'sentencepieceVersion': sp.__version__, 'goldenCases': len(samples),
    'files': {p.name: {'bytes': p.stat().st_size, 'sha256': hashlib.sha256(p.read_bytes()).hexdigest()}
              for p in [args.output / 'tokenizer.tsv', args.output / 'normalizer.bin', args.goldens]}}
(args.output / 'conversion.json').write_text(json.dumps(metadata, indent=2) + '\n', encoding='utf-8')
print('PASS: original BPE resources generated;', len(samples), 'reference cases;', metadata['files'])
