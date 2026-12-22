"""Paired frozen quick check. No generated training examples or private user content."""
import json
from pathlib import Path
import sys
import numpy as np
import onnxruntime as ort
from eval_neural_lm import tokenize

PAIRS = [
    ("我明天去上班","我明天去伤疤"),
    ("我想去超市买东西","我想去超市埋东西"),
    ("快递已经到了","快递已经倒了"),
    ("你到底想说什么","你到底想说什吗"),
    ("这算遗憾吗","这段遗憾吗"),
    ("我不明白你的意思","我不明白你的衣服"),
    ("我们一起去吃饭","我们一起去吃反"),
    ("明天记得带伞","明天记得带散"),
    ("这个故事很有意思","这个故事很有一丝"),
    ("他们看得津津有味","他们看得金金有位"),
    ("你怎么还没有睡","你怎么还没有有睡"),
    ("他正在申请缓考","他正在申请缓烤"),
    ("雨下得越来越大","雨下得越来月大"),
    ("我想喝一杯水","我想喝一条水"),
    ("一个部落","一条部落"),
    ("请帮我查一下订单","请帮我查一下定单单"),
    ("明天早上几点起床","明天早上几点起船"),
    ("今天的天气不错","今天的天七不错"),
    ("这个问题已经解决了","这个问题已经结绝了"),
    ("麻烦你发给我看看","麻烦你发给我看见见"),
]

def run(root):
    session_options = ort.SessionOptions()
    session_options.intra_op_num_threads = 2
    model = ort.InferenceSession(str(root/"word-lm-all-int8.onnx"),session_options,providers=["CPUExecutionProvider"])
    vocabulary = (root/"word-lm-vocab.txt").read_text(encoding="utf8").splitlines()
    ids = {x:i for i,x in enumerate(vocabulary)}
    def score(sentence):
        tokens = tokenize(sentence, ids, 8)
        if len(tokens)<2 or any(t not in ids for t in tokens): return None
        data=np.zeros((1,32),dtype=np.int64)
        data[0,:len(tokens)] = [ids[t] for t in tokens]
        z = model.run(None,{model.get_inputs()[0].name:data})[0][0]
        assert z.shape == (32,len(vocabulary))
        values = [z[i-1,data[0,i]]-np.logaddexp.reduce(z[i-1].astype('float64')) for i in range(1,len(tokens))]
        return float(np.mean(values))
    scores=[(score(x),score(y)) for x,y in PAIRS]
    return [None if a is None or b is None else int(a>b) for a,b in scores]

if __name__=="__main__":
    base=run(Path("app/src/main/assets/ranking"))
    pilot=run(Path(sys.argv[1]))
    both=[(x,y) for x,y in zip(base,pilot) if x is not None and y is not None]
    print(json.dumps(dict(n=len(PAIRS),base=base,pilot=pilot,common=len(both),
                          correct=[sum(side) for side in zip(*both)]),indent=2))
