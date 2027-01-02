"""Synthetic symbol traces through bundled ORT and production Java decision path.
Pillow is a host raster surrogate, so this does not claim touchscreen accuracy.
"""
import argparse, gzip, json, math, subprocess, tempfile
from pathlib import Path
p=argparse.ArgumentParser();p.add_argument('--classes',required=True);p.add_argument('--java',required=True);p.add_argument('--output',type=Path,required=True);a=p.parse_args()
root=Path(__file__).resolve().parents[2]
def arc(cx,cy,rx,ry,start=0,end=2*math.pi):
 return [[cx+rx*math.cos(start+(end-start)*i/32),cy+ry*math.sin(start+(end-start)*i/32)] for i in range(33)]
symbols={
 '+':[[[20,100],[180,100]],[[100,20],[100,180]]],
 '-':[[[20,100],[180,100]]], '=':[[[20,65],[180,65]],[[20,135],[180,135]]],
 '×':[[[20,20],[180,180]],[[180,20],[20,180]]],
 '÷':[[[20,100],[180,100]],arc(100,35,4,4),arc(100,165,4,4)],
 '（':[arc(140,100,70,90,math.pi/2,3*math.pi/2)],
 '）':[arc(60,100,70,90,-math.pi/2,math.pi/2)],
 '《':[[[85,20],[20,100],[85,180]],[[175,20],[110,100],[175,180]]],
 '》':[[[20,20],[85,100],[20,180]],[[110,20],[175,100],[110,180]]],
 '【':[[[70,20],[35,20],[35,180],[70,180]]],
 '】':[[[130,20],[165,20],[165,180],[130,180]]],
 '。':[arc(100,100,25,25)], '，':[[[100,70],[105,90],[95,115],[80,130]]],
 '：':[arc(100,55,4,4),arc(100,145,4,4)],
 '；':[arc(100,55,4,4),[[100,115],[105,135],[95,160],[80,175]]],
 '！':[[[100,20],[100,135]],arc(100,175,4,4)],
 '？':[[[45,45],[65,20],[115,20],[150,45],[145,75],[100,100],[100,135]],arc(100,175,4,4)],
 '“':[[[70,20],[45,45],[45,80]],[[140,20],[115,45],[115,80]]],
 '”':[[[45,20],[45,55],[20,80]],[[115,20],[115,55],[90,80]]],
 '0':[arc(100,100,60,85)], '1':[[[75,45],[100,20],[100,180]]],
 '2':[[[25,50],[55,20],[140,20],[175,50],[170,75],[25,180],[175,180]]],
 '3':[[[30,20],[165,20],[100,95],[150,100],[175,130],[155,170],[95,185],[35,160]]],
 '4':[[[130,20],[30,120],[180,120]],[[130,20],[130,180]]],
 '5':[[[160,20],[45,20],[35,90],[105,75],[155,95],[170,140],[140,175],[70,180],[25,155]]],
 '6':[[[150,20],[80,40],[40,100],[40,155],[80,180],[140,170],[165,130],[140,95],[85,95],[40,125]]],
 '7':[[[25,20],[175,20],[75,180]]],
 '8':[arc(100,60,55,40)+arc(100,140,65,45)],
 '9':[[[160,80],[130,20],[70,20],[35,55],[45,95],[95,110],[150,85],[160,40],[155,130],[120,175],[60,180]]],
 '√':[[[20,100],[45,85],[75,160],[115,20],[180,20]]],
 'tap':[[[50,50],[50.3,50.5]]],
 'short-stroke':[[[50,50],[55,51]]],
}
samples=[{'name':k,'zh':True,'group':'synthetic-symbol' if k not in ('tap','short-stroke') else 'ambiguous-mark','strokes':v} for k,v in symbols.items()]
with tempfile.TemporaryDirectory() as t:
 corpus=Path(t)/'symbols.json.gz'
 with gzip.open(corpus,'wt') as f:json.dump({'samples':samples,'source':'independent synthetic symbol trajectories; no natural-writing accuracy claim'},f)
 subprocess.run(['python',str(root/'tools/handwriting/decision_probe.py'),'--assets',str(root/'app/src/main/assets'),'--corpus',str(corpus),'--java',a.java,'--classes',a.classes,'--output',str(a.output)],check=True)
