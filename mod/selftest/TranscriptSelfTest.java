import com.liskovsoft.smartyoutubetv2.common.exoplayer.other.*;
import java.nio.file.*;
import java.util.*;

/** Runs the transcript pipeline. Args: json3File targetLang [fake] */
public class TranscriptSelfTest {
    public static void main(String[] a) throws Exception {
        String json = new String(Files.readAllBytes(Paths.get(a[0])), "UTF-8");
        String tl = a.length > 1 ? a[1] : "tr";
        TranscriptSubs.Translator tr = a.length > 2 && a[2].equals("fake")
                ? (lines, lang) -> { List<String> r = new ArrayList<>(); for (String l : lines) r.add("[" + lang + "] " + l); return r; }
                : GoogleTranslator.INSTANCE;
        long t = System.currentTimeMillis();
        String vtt = TranscriptSubs.build(json, tl, tr);
        System.out.println(vtt);
        System.err.println("built in " + (System.currentTimeMillis() - t) + " ms, cues=" + (vtt.split("-->").length - 1));
    }
}
