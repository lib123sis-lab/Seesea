package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.Set;

/** Checks label availability/decoder policy only, not actual OCR correctness. */
public final class SymbolAlphabetCoverageTest {
 public static void main(String[] args) throws Exception {
  Set<String> labels=new HashSet<>(Files.readAllLines(Paths.get(args[0]),StandardCharsets.UTF_8));
  String requested="!@~#$%^&8()_+=-`|\\][{}'\";:></?卍卐《》";
  int checked=0;
  for(int i=0;i<requested.length();){
   int cp=requested.codePointAt(i);String text=new String(Character.toChars(cp));
   if(!labels.contains(text))throw new AssertionError("Missing model label "+text);
   if(!RecognitionAlphabet.chinese(cp))throw new AssertionError("Decoder rejects "+text);
   i+=Character.charCount(cp);checked++;
  }
  System.out.println("PASS "+checked+" requested symbol labels present and allowed; no model inference");
 }
}
