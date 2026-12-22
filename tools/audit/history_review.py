"""Inventory historical code and model revisions reachable through local Git refs."""
import csv
import hashlib
import json
import re
import subprocess
import sys
from pathlib import Path

CODE = {'.java','.kt','.kts','.cpp','.h','.c','.py','.mjs','.ts','.cs','.rs','.sh','.ps1','.swift','.js','.tsx','.jsx','.bat','.cmd','.gradle','.cc','.hpp','.lua','.cmake','.go','.dart','.bash','.m','.mm','.html','.css','.sql','.xml'}
MODELS = {'.onnx','.gguf','.mdl','.model','.tflite','.ort','.pt','.safetensors','.fst','.spm'}
FLAGS = re.compile(rb'deleteRecursively|copyRecursively|\\bTODO\\b|@Deprecated|@Ignore|legacy|obsolete|noBackupFilesDir|filesDir|model-catalogue',re.I)
def git(*args):
    return subprocess.check_output(['git',*args])

def main(folder):
    folder.mkdir(exist_ok=True,parents=True)
    history = {}
    for record in git('log','--all','--format=','--raw','--no-renames','--no-abbrev','-z').split(b'\0'):
        if record.startswith(b':') and b' ' in record:
            metadata = record.split()
        elif record:
            path = record.decode('utf8')
            suffix = Path(path).suffix.lower()
            model = path.startswith('app/src/main/assets/') and (
                suffix in MODELS or path.endswith('catalogue.json') or
                ('/voice/model-' in path and suffix == '.zip') or
                (suffix == '.bin' and '/ranking/' in path))
            if not model and suffix not in CODE and Path(path).name not in ('CMakeLists.txt','Makefile','gradlew'):
                continue
            for blob in metadata[2:4]:
                if blob.strip(b'0'):
                    history[(path,blob.decode())] = model
    current = {p.decode() for p in git('ls-files','-z').split(b'\0')}
    storage = Path('app/src/main/java/org/fcitx/fcitx5/android/data/storage')
    retire = ''.join((storage/name).read_text(encoding='utf8') for name in
                     ('RetiredModelFiles.kt','LegacyHandwritingCleanup.kt'))
    retire += (storage.parent / 'lm/RankingAssets.kt').read_text(encoding='utf8')
    process = subprocess.Popen(['git','cat-file','--batch'],stdin=subprocess.PIPE,stdout=subprocess.PIPE)
    count = lines = 0
    with (folder/'code.csv').open('w',encoding='utf-8-sig',newline='') as cf, (folder/'models.csv').open('w',encoding='utf-8-sig',newline='') as mf:
        code,models = csv.writer(cf),csv.writer(mf)
        code.writerow(['path','blob','path still tracked','lines','review hints with line numbers'])
        models.writerow(['path','blob','path still tracked','source','size','sha256','digest known to cleanup (path also required)'])
        def modelrow(origin, size, digest):
            models.writerow([path,blob,path in current,origin,size,digest,digest in retire])
        for (path,blob),model in sorted(history.items()):
            process.stdin.write((blob+'\n').encode())
            process.stdin.flush()
            info = process.stdout.readline().split()
            if len(info)!=3 or info[1]!=b'blob':
                raise ValueError(info)
            data = process.stdout.read(int(info[2]))
            if process.stdout.read(1)!=b'\n':
                raise EOFError(blob)
            if not model:
                if data.startswith(b'version https://git-lfs') or b'\0' in data:
                    code.writerow([path,blob,path in current,'','binary or LFS pointer'])
                    continue
                rows = data.splitlines()
                hits = [str(i)+':'+m[0].decode() for i,line in enumerate(rows,1) if (m:=FLAGS.search(line))]
                code.writerow([path,blob,path in current,len(rows),' '.join(hits)])
                lines += len(rows)
                count += 1
            elif path.endswith('catalogue.json'):
                def walk(obj,origin):
                    if isinstance(obj,list):
                        for i,part in enumerate(obj): walk(part,origin+'/'+str(i))
                    elif isinstance(obj,dict):
                        for k,v in obj.items():
                            if isinstance(v,str) and re.fullmatch('[0-9a-f]{64}',v):
                                modelrow(origin+'/'+str(obj.get('name',k)),obj.get('bytes',obj.get('archiveBytes')),v)
                            elif isinstance(v,(dict,list)): walk(v,origin+'/'+k)
                walk(json.loads(data),'catalogue')
            elif data.startswith(b'version https://git-lfs'):
                modelrow('lfs',int(data.splitlines()[2].split()[1]),data.splitlines()[1].split(b':')[1].decode())
            else:
                modelrow('git',len(data),hashlib.sha256(data).hexdigest())
    process.stdin.close()
    if process.wait(): raise RuntimeError('git cat-file failed')
    print('code revisions',count,'lines across revisions',lines)
if __name__ == '__main__':
    main(Path(sys.argv[1]))
