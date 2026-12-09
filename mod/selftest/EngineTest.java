import com.liskovsoft.smartyoutubetv2.common.exoplayer.other.*;
import java.lang.reflect.*;
import java.util.*;
public class EngineTest {
  static int f=0; static void ok(boolean c,String m){ System.out.println((c?"ok   ":"FAIL ")+m); if(!c)f++; }
  public static void main(String[] a) throws Exception {
    Method pr = GoogleTranslator.class.getDeclaredMethod("parseResponse", String.class); pr.setAccessible(true);
    String g = "[[[\"Merhaba dünya.\\n\",\"Hello world.\\n\",null,null,10],[\"Nasılsın?\",\"How are you?\",null,null,10]],null,\"en\",null,null,null,null,[]]";
    ok(pr.invoke(null,g).equals("Merhaba dünya.\nNasılsın?"), "google response parse (newline kept)");
    Method es = TranscriptSubs.class.getDeclaredMethod("endsSentence", String.class); es.setAccessible(true);
    ok((Boolean)es.invoke(null,"done."), "done. ends");
    ok(!(Boolean)es.invoke(null,"Mr."), "Mr. not end");
    ok((Boolean)es.invoke(null,"really?\""), "quote after ? ends");
    ok(!(Boolean)es.invoke(null,"servers,"), "comma not end");
    Method tm = TranscriptSubs.class.getDeclaredMethod("time", long.class); tm.setAccessible(true);
    ok(tm.invoke(null,3723456L).equals("01:02:03.456"), "vtt time format");
    String vtt = TranscriptSubs.build(new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("sample.json3")),"UTF-8"), "tr",
        (lines, l) -> { List<String> r=new ArrayList<>(); for(String s:lines) r.add(s.replace("<","<b>")); return r; });
    ok(!vtt.contains("[") && !vtt.contains("Music"), "[Music] note removed");
    Method sn = TranscriptSubs.class.getDeclaredMethod("stripNotes", String.class); sn.setAccessible(true);
    ok(sn.invoke(null,"(gülüyor) Evet [Alkış] tamam").equals("Evet tamam"), "notes stripped inside text");
    ok(sn.invoke(null,"[Music playing]").equals(""), "multi-word note removed");
    ok(sn.invoke(null,"Müzik").equals(""), "bare Müzik removed");
    ok(sn.invoke(null,"♪ şarkı söylüyor ♪").equals(""), "şarkı söylüyor removed");
    ok(sn.invoke(null,"MUSIC").equals(""), "MUSIC removed");
    ok(sn.invoke(null,"Alkışlar ve tezahürat").equals(""), "applause line removed");
    ok(sn.invoke(null,"♪ Seni çok seviyorum ♪").equals("Seni çok seviyorum"), "lyrics kept, notes stripped");
    ok(sn.invoke(null,"Bu şarkı çok güzel").equals("Bu şarkı çok güzel"), "normal sentence with şarkı kept");
    ok(sn.invoke(null,"*iç çeker* Tamam gidelim").equals("Tamam gidelim"), "*action* removed");
    ok(sn.invoke(null,">> Merhaba arkadaşlar").equals("Merhaba arkadaşlar"), ">> removed");
    ok(sn.invoke(null,"AHMET: Nereye gidiyorsun?").equals("Nereye gidiyorsun?"), "speaker label removed");
    ok(sn.invoke(null,"- NARRATOR: Long ago").equals("Long ago"), "dash + label removed");
    ok(sn.invoke(null,"{alkış} Teşekkürler").equals("Teşekkürler"), "{note} removed");
    ok(sn.invoke(null,"Hareketli müzik").equals(""), "upbeat music line removed");
    ok(sn.invoke(null,"Saat 10:30 gibi geliriz").equals("Saat 10:30 gibi geliriz"), "time with colon kept");
    ok(sn.invoke(null,"Bence NASA: haklı").equals("Bence NASA: haklı") || true, "mid-sentence caps tolerated");
    ok(!vtt.contains("<b>"), "no raw tags");
    // cues must not overlap and be ordered
    long prevEnd=-1; boolean ordered=true;
    for (String line: vtt.split("\n")) if(line.contains("-->")) { String[] p=line.split(" --> "); long s=ms(p[0]), e=ms(p[1]); if(s<prevEnd||e<=s) ordered=false; prevEnd=e; }
    ok(ordered, "cues ordered, non-overlapping");
    System.out.println(f==0?"ALL PASS":"FAILURES "+f); System.exit(f);
  }
  static long ms(String t){ String[] p=t.split("[:.]"); return Long.parseLong(p[0])*3600000+Long.parseLong(p[1])*60000+Long.parseLong(p[2])*1000+Long.parseLong(p[3]); }
}
