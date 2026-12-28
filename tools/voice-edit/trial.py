# SPDX-License-Identifier: LGPL-2.1-or-later
from pathlib import Path
import re, sys, requests, json, time, subprocess as sp, socket, statistics, hashlib,os
def norm(s):
    s=re.sub(r'(?<!\d)\.|\.(?!\d)','',s)
    return re.sub(r'[，！。、；：‘’“”？!?,;:"\s…]','',s)
def run(name,cases='cases.tsv',prefix=''):
    result=[]
    system=Path('system.txt').read_text(encoding='utf-8').rstrip()
    ws=Path(name+'.gguf')
    with socket.socket() as s:
        s.bind(('127.0.0.1',0))
        port=s.getsockname()[1]
    host=f'http://127.0.0.1:{port}'
    ss=requests.Session()
    ss.trust_env=False
    exe=str(Path('runtime/llama-server.exe').absolute())
    data=Path(prefix+name+'.json')
    with open(name+'.log','w',encoding='utf-8') as log:
        start=time.monotonic()
        proc=sp.Popen([exe,'-m',str(ws),'--host','127.0.0.1','--port',str(port),'-ngl','0','-c','1536','-t','5','-tb','5','-np','1','--no-webui'],stdout=log,stderr=sp.STDOUT,creationflags=getattr(sp,'CREATE_NO_WINDOW',0))
        try:
            for _ in range(300):
                if proc.poll() is not None:raise RuntimeError('load failed '+name)
                try:
                    if ss.get(host+'/health',timeout=1).ok: break
                except requests.RequestException:pass
                time.sleep(.1)
            else:raise TimeoutError(name)
            print('loaded', name, round(time.monotonic()-start,3),flush=True)
            for idx,line in enumerate(Path(cases).read_text(encoding='utf-8-sig').splitlines(),1):
                if not line:continue
                kind,x,ref=line.split('\t')
                prompt=f'<|im_start|>system\n{system}<|im_end|>\n<|im_start|>user\n{x}<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n'
                r=ss.post(host+'/completion',json=dict(prompt=prompt,stream=False,n_predict=112,temperature=0,seed=42,repeat_penalty=1.,cache_prompt=True,stop=['<|im_end|>','<|im_start|>']),timeout=90)
                r.raise_for_status()
                y=r.json()
                out=y['content'].strip()
                t=y['timings']
                result.append(dict(id=idx,kind=kind,raw=x,ref=ref,out=out,match=(norm(out)==norm(ref)),ms=round(t['prompt_ms']+t['predicted_ms'],2),truncated=y.get('stopped_limit',False)))
                data.write_text(json.dumps(result,ensure_ascii=False,indent=1),encoding='utf-8')
            print(name,ws.stat().st_size,hashlib.sha256(ws.read_bytes()).hexdigest(),len(result),sum(o['match'] for o in result),statistics.median(o['ms'] for o in result),flush=True)
        finally:
            proc.terminate()
            proc.wait(15)

