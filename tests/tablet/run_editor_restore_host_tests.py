#!/usr/bin/env python3
"""Execute production editor-start restoration with fake Android/native boundaries.
No tablet, hardware or rendering acceptance is claimed.
"""
import argparse,os,subprocess,sys,tempfile
from pathlib import Path
ROOT=Path(__file__).resolve().parents[2];sys.path.insert(0,str(ROOT/'tests/lifecycle'))
from test_lifecycle_contracts import body
p=argparse.ArgumentParser();p.add_argument('--java',type=Path,required=True);p.add_argument('--gradle-lib',type=Path,required=True);a=p.parse_args()
src=ROOT/'app/src/main/java/org/fcitx/fcitx5/android/input/FcitxInputMethodService.kt'
s=Path(os.environ['SOURCE_OVERRIDE']).read_text(encoding='utf-8') if os.environ.get('SOURCE_OVERRIDE') else src.read_text(encoding='utf-8')
mode_source=(ROOT/'app/src/main/java/org/fcitx/fcitx5/android/input/modes/InputModeController.kt').read_text(encoding='utf-8')
ready_start=mode_source.index('                    val engine = if (target == Mode.ENGLISH)')
ready_end=mode_source.index('                    val enabled',ready_start)
ready=mode_source[ready_start:ready_end]
start_method=body(s,'override fun onStartInput(attribute: EditorInfo, restarting: Boolean)')
# Only the unrelated UI teardown and learning hooks are outside this host test.
revision='revisions.editorChanged()'
start=start_method[start_method.index('        val flags = CapabilityFlags.fromEditorInfo(attribute)'):
                   start_method.index('        searchKeys.started(attribute, restarting)')]
if start_method.index(revision) > start_method.index(start):
    raise AssertionError('editor revision must be assigned before engine work is queued')
surface_method=body(s,'override fun onStartInputView(info: EditorInfo, restarting: Boolean)')
surface=surface_method[surface_method.index('        val virtualKeyboard = UiTiming.measure('):
                       surface_method.index('        val inputViewFinishedAt =')]
small=s[s.index('    internal fun compactKeyboardMode()'):s.index('    private fun onKeyboardPreferencesChanged()')]
small+=s[s.index('    internal fun selectCompactKeyboard('):s.index('    internal fun restoreFullKeyboard()')]
code=r'''package probe
import org.fcitx.fcitx5.android.input.EditorRevisions
import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboard
import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboardSession

class EditorInfo(val password:Boolean=false,val packageName:String="host")
class Flags
object CapabilityFlags {fun fromEditorInfo(info:EditorInfo)=Flags()}
object Context {const val MODE_PRIVATE=0}
object UiTiming {fun <T> measure(name:String,budget:Long,block:()->T)=block()}
object StartupWorkPolicy {
 const val SEGMENT_BUDGET_MS=16L
 enum class Task(val id:String) {INPUT_DEVICE_EVAL("eval"),INPUT_VIEW_START("start")}
}
object SystemClock {fun elapsedRealtime()=0L}
object FloatingAutoWindow {fun isWindowedHost(s:Service)=false}
class Binding(val uid:Int)
class Prefs {var mode="PINYIN";fun getString(k:String,d:String)=mode}
class Engine {
 var current="keyboard-us";var capChanges=0;var focused=false
 fun activate(uid:Int,pkg:String){current="keyboard-us"}
 fun focus(v:Boolean){focused=v}
 fun setCapFlags(f:Flags){capChanges++}
 fun activateIme(e:String){current=e}
}
class Device {
 val isVirtualKeyboard get()=virtual
 var virtual=false
 fun onStartInput(i:EditorInfo){}
 fun evaluateOnStartInputView(i:EditorInfo,s:Service)=virtual
}
class Surface {
 var starts=0;var wasVirtual=true
 fun startInput(i:EditorInfo,c:Flags,r:Boolean,v:Boolean){starts++;wasVirtual=v}
}
class Cache {fun forUid(uid:Int)="synthetic.application"}
enum class Mode {PINYIN,ENGLISH}
class KeySym(val value:Int)
object FcitxKeyMapping {const val FcitxKey_Escape=1}
object KeyStates {const val Virtual=1}
object NativeInputOwnership {
 fun finishingEnglish(word:String?, block:()->Unit)=block()
}
class ModeProbe {
 val retainedEnglish:String?=null
 var engine="pinyin";var resets=0;var escapes=0
 val profile:String?=null
 var clientPreeditCached=""
 class Panel(val preedit:String)
 val inputPanelCached=Panel("")
 class Input(val uniqueName:String)
 fun currentIme()=Input(engine)
 fun current()=true
 fun reset(){resets++}
 fun sendKey(key:KeySym,state:Int){escapes++}
 fun awaitFcitxJob(f:()->Unit)=f()
 fun restore(preserveComposition:Boolean,target:Mode,switching:Boolean=false)=awaitFcitxJob { READY_BODY }
}
class Connection {var requests=0;fun monitorCursorAnchor(){requests++}}
class Service {
 val currentInputConnection:Connection?=Connection()
 val syntheticTimingEditor=false
 private val learningEvidence=object {fun startSession(){}}
 private val revisions=EditorRevisions()
 private val editorSession get()=revisions.session
 private val keyboardSession=CompactKeyboardSession()
 val editorActive=true
 val serviceDestroyed=false
 var capabilityFlags=Flags();var currentInputBinding:Binding?=Binding(1);val pkgNameCache=Cache()
 val prefs=Prefs();val engine=Engine();val queue=mutableListOf<Engine.()->Unit>()
 val inputDeviceMgr=Device();val inputView:Surface?=Surface()
 fun getSharedPreferences(n:String,m:Int)=prefs
 fun postFcitxJob(block:Engine.()->Unit){queue.add(block)}
 fun drain(){queue.toList().forEach{engine.it()};queue.clear()}
 var layoutChanges=0
 fun applyKeyboardMode(){layoutChanges++}
 SMALL_BODY
 fun onStartInput(attribute:EditorInfo,restarting:Boolean){REVISION_BODY
 START_BODY}
 fun startSurface(info:EditorInfo,restarting:Boolean){SURFACE_BODY}
}
fun main(){
 var checks=0;fun verify(ok:Boolean){checks++;check(ok){"editor restoration check $checks"}}
 val s=Service();s.onStartInput(EditorInfo(),false);s.drain();verify(s.engine.current=="pinyin");verify(s.engine.focused);verify(s.currentInputConnection!!.requests==1)
 // New per-app native context defaults to English before restoration; no visible soft keyboard is needed.
 s.currentInputBinding=Binding(2);s.onStartInput(EditorInfo(),false);s.drain();verify(s.engine.current=="pinyin")
 s.inputDeviceMgr.virtual=false;s.startSurface(EditorInfo(),false);verify(s.inputView!!.starts==1 && !s.inputView.wasVirtual)
 s.inputDeviceMgr.virtual=true;s.startSurface(EditorInfo(),false);verify(s.inputView!!.starts==2 && s.inputView.wasVirtual)
 s.prefs.mode="ENGLISH";s.onStartInput(EditorInfo(),false);s.drain();verify(s.engine.current=="keyboard-us")
 s.prefs.mode="PINYIN";s.onStartInput(EditorInfo(true),false);s.drain();verify(s.engine.current=="keyboard-us")
 s.prefs.mode="HANDWRITING";s.onStartInput(EditorInfo(),true);s.drain();verify(s.engine.current=="pinyin")
 verify(s.engine.capChanges==5)
 verify(!s.tabletSmallKeyboardMode())
 val game=EditorInfo(packageName="game")
 s.onStartInput(game,false);s.drain();verify(s.tabletSmallKeyboardMode())
 s.selectCompactKeyboard(CompactKeyboard.Mode.FULL)
 verify(!s.tabletSmallKeyboardMode() && s.layoutChanges==1)
 s.onStartInput(game,true);s.drain();verify(!s.tabletSmallKeyboardMode())
 s.selectCompactKeyboard(CompactKeyboard.Mode.FLOATING)
 verify(s.tabletSmallKeyboardMode() && s.layoutChanges==2)
 s.onStartInput(EditorInfo(),false);s.drain();verify(!s.tabletSmallKeyboardMode())
 // The older queued startup must not activate an engine after another editor takes over.
 val before=s.engine.capChanges
 s.prefs.mode="ENGLISH";s.onStartInput(EditorInfo(),false)
 s.prefs.mode="PINYIN";s.onStartInput(EditorInfo(),false)
 s.drain();verify(s.engine.current=="pinyin" && s.engine.capChanges==before+1)
 val m=ModeProbe();m.restore(true,Mode.PINYIN);verify(m.resets==0)
 m.engine="keyboard-us";m.restore(true,Mode.PINYIN);verify(m.resets==1)
 m.engine="pinyin";m.restore(false,Mode.PINYIN);verify(m.resets==1)
 m.clientPreeditCached="pending"
 m.restore(false,Mode.PINYIN,switching=true);verify(m.resets==2 && m.escapes==1)
 println("PASS production editor-start restoration: $checks checks; Android/native boundaries are fakes")
}
'''.replace('START_BODY',start).replace('SURFACE_BODY',surface).replace('READY_BODY',ready).replace('REVISION_BODY',revision).replace('SMALL_BODY',small)
compact='''package org.fcitx.fcitx5.android.input.adaptive
object CompactKeyboard {
 enum class Mode {FULL,FLOATING,HANDED,ONE_HAND}
 var selected=Mode.FULL
 fun mode()=selected
 fun autoFloat(host:String?,windowed:Boolean)=host=="game"
 fun applySplit(enabled:Boolean){}
 fun select(mode:Mode){selected=mode}
}
'''
store='''package org.fcitx.fcitx5.android.data.keyboard
object KeyboardModeStore {
 fun of(context:Any)=this
 fun snapshot()=this
 val selected get()=this
 val profile:String?=null
}
'''
password='''package org.fcitx.fcitx5.android.input.handwriting
object HandwritingWindow {fun isPassword(info:probe.EditorInfo)=info.password}
'''
with tempfile.TemporaryDirectory(prefix='editor-restore-') as folder:
 t=Path(folder);c=t/'classes';c.mkdir();(t/'Probe.kt').write_text(code,encoding='utf-8');(t/'Password.kt').write_text(password,encoding='utf-8')
 (t/'Compact.kt').write_text(compact,encoding='utf-8')
 (t/'Store.kt').write_text(store,encoding='utf-8')
 cp=str(next(a.gradle_lib.glob('kotlin-stdlib-*.jar')))
 subprocess.run([str(a.java),'-cp',str(a.gradle_lib/'*'),'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler','-no-stdlib','-no-reflect','-classpath',cp,'-nowarn','-d',str(c),str(src.parent/'adaptive/CompactKeyboardSession.kt'),str(src.parent/'EditorRevisions.kt'),*[str(file) for file in t.glob('*.kt')]],check=True)
 subprocess.run([str(a.java),'-cp',str(c)+os.pathsep+cp,'probe.ProbeKt'],check=True)
