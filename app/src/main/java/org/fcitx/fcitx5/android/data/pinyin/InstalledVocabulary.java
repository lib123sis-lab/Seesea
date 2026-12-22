// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.pinyin;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Optional speech correction vocabulary comes only from installed, enabled small packs. */
public final class InstalledVocabulary {
    public interface Exporter { void text(File binary, File text) throws Exception; }
    private InstalledVocabulary() {}
    public static List<String> forSpeech(File directory,File cache,Exporter exporter) throws Exception {
        File[] files=directory.listFiles(file->file.isFile()&&file.getName().endsWith(".dict")&&file.length()<=2L*1024*1024);
        if(files==null)return Collections.emptyList();
        Arrays.sort(files,Comparator.comparing(File::getName));
        LinkedHashSet<String> words=new LinkedHashSet<>();
        // Reserve a share for each enabled pack so a large alphabetically
        // earlier dictionary cannot hide every newer pack from speech review.
        // A separate bounded overflow fills any unused shares afterwards.
        LinkedHashSet<String> overflow=new LinkedHashSet<>();
        int share=files.length==0?0:Math.max(1,8000/files.length);
        for(File binary:files) {
            if(words.size()>=8000)break;
            int fromPack=0;
            File text=File.createTempFile("installed-speech-",".txt",cache);
            try {
                exporter.text(binary,text);
                try(BufferedReader reader=new BufferedReader(new InputStreamReader(new FileInputStream(text),StandardCharsets.UTF_8))) {
                    String line;
                    while((line=reader.readLine())!=null) {
                        int space=line.indexOf(' ');
                        if(space<0)continue;
                        String word=line.substring(0,space);
                        boolean han=true;
                        for(int i=0;i<word.length();i++)if(word.charAt(i)<0x4e00||word.charAt(i)>0x9fff){han=false;break;}
                        boolean latin=word.length()>=2 && word.length()<=24;
                        for(int i=0;latin && i<word.length();i++) {
                            char c=word.charAt(i);
                            latin=(c>='a' && c<='z') || (c>='A' && c<='Z');
                        }
                        if((word.length()>=3 && word.length()<=24 && han) || latin) {
                            if(fromPack<share && words.add(word)) {
                                fromPack++;
                                overflow.remove(word);
                            } else if(fromPack>=share && overflow.size()<8000 && !words.contains(word)) {
                                overflow.add(word);
                            }
                        }
                        if(words.size()>=8000 || (fromPack>=share && overflow.size()>=8000))break;
                    }
                }
            } finally { text.delete(); }
        }
        for(String word:overflow) {
            if(words.size()>=8000)break;
            words.add(word);
        }
        return new ArrayList<>(words);
    }
}
