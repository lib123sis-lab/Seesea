"""Release smoke test for 1080x2400 API 35 emulator, default 26-key IME and M23Activity."""
import re, subprocess, sys, xml.etree.ElementTree as ET

CASES=dict(duomeinika='多梅尼卡', manyi='满意', gurenbuqi='古人不欺', kuake='夸克', xhs='小红书',
           shanghaishi='上海市', jintian='今天', hahaha='哈哈哈', beijing='北京', nihao='你好')
KEYS={k:f'input tap {start+i*108} {y};' for row,start,y in [('qwertyuiop',54,1640),('asdfghjkl',108,1824),('zxcvbnm',216,1998)] for i,k in enumerate(row)}
PACKAGE='seesea.ime'
FIXTURE='org.fcitx.v058fixture/.M23Activity'

def run(adb,serial,repeats,nine=False):
    if repeats < 1:
        raise ValueError('Positive repetition count required')
    keys=KEYS
    cases=CASES
    if nine:
        keys={str(d):f'input tap {260+((d-1)%3)*270} {1640+((d-1)//3)*180};' for d in range(2,10)}
        keys['-']='input tap 1010 1640;sleep 0.4;'
        cases={'64426':'你好','64426-6':'你好','5468426':'今天','2345464':'北京'}
    if not re.fullmatch(r'emulator-\d+',serial):
        raise ValueError('Use an emulator serial')
    def shell(cmd):
        return subprocess.check_output([adb,'-s',serial,'shell',cmd],timeout=35).decode().strip()
    if shell('getprop ro.kernel.qemu')!='1' or '1080x2400' not in shell('wm size'):
        raise ValueError('Wrong emulator profile')
    if shell('settings get secure default_input_method')!=PACKAGE+'/org.fcitx.fcitx5.android.input.FcitxInputMethodService':
        raise ValueError('Select Seesea release IME first')
    shell(f'am start -W -n {FIXTURE}; sleep 1')
    def check_foreground():
        if FIXTURE.replace('/.', '/org.fcitx.v058fixture.') not in shell('dumpsys window | grep mCurrentFocus'):
            raise RuntimeError('Fixture lost focus')
    check_foreground()
    shell('input tap 220 288;sleep 1')
    pid=shell('pidof '+PACKAGE)
    failures=0
    for i in range(repeats):
        for code,expected in cases.items():
            check_foreground()
            taps=''.join(keys[k] for k in code)
            raw=shell(f'input tap 780 288;sleep 0.9;{taps}sleep 0.7;input tap 205 1464;sleep 0.7;uiautomator dump /data/local/tmp/seesea70-{pid}.xml >/dev/null && cat /data/local/tmp/seesea70-{pid}.xml; rm -f /data/local/tmp/seesea70-{pid}.xml')
            xml=ET.fromstring(raw[raw.index('<hierarchy'):raw.index('</hierarchy>')+12])
            ok=any(n.get('text','').startswith(f'text=[{expected}] composing=[]') for n in xml.iter('node'))
            if shell('pidof '+PACKAGE)!=pid:
                raise RuntimeError('IME restarted on '+code)
            failures+=int(not ok)
            print(i,code,'PASS' if ok else 'FAIL',flush=True)
        print(shell('dumpsys meminfo '+PACKAGE+' | grep "TOTAL PSS"'),flush=True)
    return failures

if __name__=='__main__':
    sys.exit(int(bool(run(sys.argv[1],sys.argv[2],int(sys.argv[3]),'--nine' in sys.argv))))
