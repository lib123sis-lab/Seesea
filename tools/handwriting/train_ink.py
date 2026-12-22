# SPDX-License-Identifier: LGPL-2.1-or-later
"""Train quantized class centroids over ink-density features. Inputs are OFL typefaces only."""
import argparse, hashlib, json, struct
from pathlib import Path
import numpy as np
from fontTools.ttLib import TTFont
from PIL import ImageFont, Image, ImageFilter
from label_coverage import ASSETS, han, stroke_labels

def normalize(x):
    return x / np.maximum(1.e-6, np.linalg.norm(x, axis=-1, keepdims=True))

def build(font, dest):
    key = hashlib.sha256(font.read_bytes()).hexdigest()
    cache = dest / (key + '.npz')
    if not cache.exists():
        face = ImageFont.truetype(str(font), 64, layout_engine=ImageFont.Layout.BASIC)
        cmap = TTFont(font).getBestCmap()
        labels = sorted(han(map(chr, cmap)))
        xs, ys = [], []
        for label in labels:
            mask = face.getmask(label, mode='L')
            im = Image.frombytes('L', mask.size, bytes(mask))
            if im.getbbox() is None: continue
            im = im.crop(im.getbbox()).resize((48,48),Image.Resampling.BILINEAR)
            # Four views: original, thickened ink and two offsets simulating pen slant.
            views = [im, im.filter(ImageFilter.MaxFilter(3))]
            for slant in [-.08,.08]:
                views.append(im.transform((48,48),Image.Transform.AFFINE,(1,slant,-24*slant,0,1,0),Image.Resampling.BILINEAR))
            xs.append([np.asarray(v.resize((16,16),Image.Resampling.BOX)) for v in views])
            ys.append(ord(label))
        np.savez(cache, x=np.asarray(xs), y=np.asarray(ys))
    with np.load(cache) as f:
        x=f['x'].reshape(-1,4,256).astype('float32') / 255
        y=f['y']
        keep=(y<0x4dc0)|(y>=0x4e00)
        x,y=x[keep],y[keep]
    print(font.name,len(y),flush=True)
    return key,y,normalize(np.sqrt(x))

def train(args):
    args.work.mkdir(parents=True, exist_ok=True)
    models=[]
    hashes={}
    for file in args.fonts:
        key,y,x=build(file,args.work)
        hashes[file.name]=key
        models.append((y,normalize(x.mean(axis=1))))
    y=np.concatenate([m[0] for m in models])
    x=np.concatenate([m[1] for m in models])
    # Shared regularized whitening for correlated spatial bins. Fold into class weights.
    mu=x.mean(axis=0)
    x-=mu
    eig,U=np.linalg.eigh(x.T@x/len(x))
    whit=(U*(np.maximum(0,eig)+.001)**(-.25))@U.T
    W=normalize(x@whit)@whit.T
    scale=np.abs(W).max()/127
    q=np.rint(W/scale).astype('int8')
    bias=q.astype('float32')@mu
    data=args.work/'ink-centroids.bin'
    with data.open('wb') as out:
        out.write(struct.pack('>II',0x53494E31,len(y)))
        for i,label in enumerate(y):
            out.write(struct.pack('>If',label,bias[i]))
            out.write(q[i].tobytes())
    base=han((ASSETS/'characters.txt').read_text(encoding='utf8').splitlines()) | han(stroke_labels((ASSETS/'handwriting-zh_CN.model').read_bytes()))
    labels=set(map(chr,y))
    summary=dict(fonts=hashes,original=len(base),classes=len(labels),new=len(labels-base),combined=len(labels|base),templates=len(y),sha256=hashlib.sha256(data.read_bytes()).hexdigest())
    if args.test:
        test_hash,ty,tx=build(args.test,args.work)
        summary['test']={args.test.name:test_hash}
        rng=np.random.default_rng(180)
        weights=q.astype('float32').T
        for name,pool in [('common',base&labels),('additional',labels-base)]:
            ids=np.where(np.isin(ty,list(map(ord,pool))))[0]
            ids=rng.choice(ids,min(800,len(ids)),replace=False)
            answers=[]
            for i in range(0,len(ids),40):
                j=ids[i:i+40]
                scores=tx[j,0]@weights-bias
                for label,row in zip(ty[j],scores):
                    choices=list(dict.fromkeys(y[np.argsort(-row)[:6*len(models)]]))[:5]
                    answers.append([choices[0]==label,label in choices])
            summary[name]=[len(ids),*np.sum(answers,axis=0).tolist()] if answers else [0,0,0]
    (args.work/'ink-report.json').write_text(json.dumps(summary,indent=2),encoding='utf8')
    print(summary)
if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('work',type=Path)
    p.add_argument('fonts',type=Path,nargs='+')
    p.add_argument('--test',type=Path)
    train(p.parse_args())
