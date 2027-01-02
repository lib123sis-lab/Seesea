"""Execute the shared production font/SP setter. Android TextView is a boundary double;
actual font rasterization and row height still require device/instrumentation execution.
"""
import os, subprocess, tempfile
from pathlib import Path
root=Path(__file__).resolve().parents[2]
lib=Path(os.environ['GRADLE_LIB']);java=os.environ['JAVA']
stubs={
 'Typeface.kt': 'package android.graphics\nclass Typeface { companion object { val DEFAULT=Typeface() } }',
 'TypedValue.kt': 'package android.util\nobject TypedValue { const val COMPLEX_UNIT_SP=2 }',
 'TextView.kt': '''package android.widget
open class TextView(val scaledDensity:Float) {
 var typeface=android.graphics.Typeface()
 var textSize=14f;var unit=-1
 fun setTextSize(unit:Int,size:Float) {this.unit=unit;textSize=size*scaledDensity}
}
class Button(density:Float):TextView(density)
''',
 'TypographyTest.kt': '''import android.graphics.Typeface
import android.widget.*
import android.util.TypedValue
import org.fcitx.fcitx5.android.input.candidates.CandidateTypography
fun main() {
 var checks=0
 for(scale in listOf(1f,1.5f,2f,2.5f)) {
  val keyboard=TextView(scale);val handwriting=Button(scale)
  CandidateTypography.apply(keyboard);CandidateTypography.apply(handwriting)
  check(keyboard.unit==TypedValue.COMPLEX_UNIT_SP&&handwriting.unit==TypedValue.COMPLEX_UNIT_SP);checks++
  check(keyboard.textSize==20f*scale&&handwriting.textSize==keyboard.textSize);checks++
  check(keyboard.typeface===Typeface.DEFAULT&&handwriting.typeface===keyboard.typeface);checks++
 }
 println("CandidateTypography production setter: $checks checks passed; Android glyph rasterization not executed")
}
'''}
with tempfile.TemporaryDirectory() as t:
 tmp=Path(t)
 for name,text in stubs.items():(tmp/name).write_text(text)
 cp=os.pathsep.join(map(str,[next(lib.glob('kotlin-stdlib-*.jar')),next(lib.glob('annotations-*.jar')),tmp]))
 subprocess.run([java,'-cp',str(lib/'*'),'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler','-no-stdlib','-no-reflect','-nowarn','-classpath',cp,'-d',str(tmp),str(root/'app/src/main/java/org/fcitx/fcitx5/android/input/candidates/CandidateTypography.kt'),*map(str,tmp.glob('*.kt'))],check=True)
 subprocess.run([java,'-cp',cp,'TypographyTestKt'],check=True)
