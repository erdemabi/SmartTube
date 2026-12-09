import com.liskovsoft.smartyoutubetv2.common.exoplayer.other.SubtitleHold;
import java.util.*;
public class HoldTest {
  static int fails=0;
  static void eq(Object a, Object b, String m){ if(!a.equals(b)){fails++; System.out.println("FAIL "+m+": got "+a+" want "+b);} else System.out.println("ok   "+m); }
  static List<String> L(String... s){ return Arrays.asList(s); }
  public static void main(String[] a){
    // 1) short translated cue (300ms) stays for its reading time
    SubtitleHold h=new SubtitleHold();
    String s1="Bugün size çok önemli bir şey göstereceğim."; // 43 chars -> 1000+2580=3580ms
    eq(h.update(L(s1),1000), L(s1), "shown");
    eq(h.update(L(),1300), L(s1), "kept after player removed it");
    eq(h.nextExpiry(), 1000L+3580, "expiry time");
    eq(h.expire(4579), L(s1), "still there just before expiry");
    eq(h.expire(4580), L(), "gone at expiry");
    // 2) new line arrives before old one read -> stacked, old on top
    h=new SubtitleHold();
    h.update(L("Birinci cümle."),0); h.update(L(),200);
    eq(h.update(L("İkinci cümle burada."),400), L("İkinci cümle burada."), "new line replaces held one (no stacking)");
    // 3) max 2 lines
    h.update(L(),500); eq(h.update(L("Üçüncü."),600), L("Üçüncü."), "next line replaces again");
    // 4) long-lasting normal sub: not removed while player still shows it
    h=new SubtitleHold();
    h.update(L("Uzun süren normal altyazı"),0);
    eq(h.expire(10000), L("Uzun süren normal altyazı"), "active never expires");
    eq(h.update(L(),10000), L(), "already past hold when player removes it -> gone");
    // 5) growing ASR line replaces previous copy, no duplicates
    h=new SubtitleHold();
    h.update(L("merhaba"),0); h.update(L(),100);
    eq(h.update(L("merhaba arkadaşlar"),200), L("merhaba arkadaşlar"), "growing line replaces");
    // 6) blank/whitespace ignored
    h=new SubtitleHold();
    eq(h.update(L("  ","\n"),0), L(), "blank ignored");
    eq(h.nextExpiry(), -1L, "nothing pending");
    // 7) min and max hold
    eq(SubtitleHoldAccess.hold("a"), 2000L, "min hold");
    StringBuilder b=new StringBuilder(); for(int i=0;i<300;i++) b.append('x');
    eq(SubtitleHoldAccess.hold(b.toString()), 7000L, "max hold");
    System.out.println(fails==0?"ALL PASS":"FAILURES: "+fails);
    System.exit(fails);
  }
}
