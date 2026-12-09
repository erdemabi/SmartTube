package com.liskovsoft.smartyoutubetv2.common.exoplayer.other;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * MOD: builds sentence-by-sentence translated subtitles from a YouTube transcript.<br/>
 * YouTube's own auto-translate groups 2-3 sentences into one late cue. Here the original
 * transcript (json3, word timings) is split into sentences, each sentence is translated,
 * and shown from the moment the original sentence starts, as standard subtitles.<br/>
 * Pure Java (no Android classes) so it can be tested on a plain JVM.
 */
public final class TranscriptSubs {
    /** Translates lines, keeping order and count. */
    public interface Translator {
        List<String> translate(List<String> lines, String targetLang) throws IOException;
    }

    static final long MAX_GAP_MS = 2_000;          // a pause this long always ends a sentence
    static final long UNPUNCTUATED_GAP_MS = 500;    // pause that ends a sentence when the transcript has no punctuation
    static final long WORD_BASE_MS = 150;           // estimated spoken length of an ASR word
    static final long WORD_PER_CHAR_MS = 60;
    static final long WORD_MAX_MS = 700;
    static final int MAX_CHARS = 150;               // longer sentences are split (at a comma if possible)
    static final int MAX_CHARS_UNPUNCTUATED = 90;
    static final long READ_BASE_MS = 800;
    static final long READ_PER_CHAR_MS = 55;
    static final long READ_MIN_MS = 1_500;
    static final long READ_MAX_MS = 7_000;

    private static final String[] ABBREVIATIONS = {
            "mr.", "mrs.", "ms.", "dr.", "prof.", "st.", "vs.", "etc.", "e.g.", "i.e.", "jr.", "sr.", "u.s."
    };

    static final class Token {
        final String text;
        final long start;
        long end;

        Token(String text, long start, long end) {
            this.text = text;
            this.start = start;
            this.end = end;
        }
    }

    public static final class Sentence {
        public final String text;
        public final long start;
        public final long end;

        Sentence(String text, long start, long end) {
            this.text = text;
            this.start = start;
            this.end = end;
        }
    }

    private TranscriptSubs() {
    }

    /**
     * Full pipeline: json3 transcript in, WebVTT out.
     */
    public static String build(String json3, String targetLang, Translator translator) throws IOException {
        List<Sentence> sentences = segment(parseJson3(json3));
        if (sentences.isEmpty()) {
            throw new IOException("Transcript is empty");
        }
        List<String> texts = new ArrayList<>();
        for (Sentence s : sentences) {
            texts.add(s.text);
        }
        List<String> translated = translator.translate(texts, targetLang);
        if (translated == null || translated.size() != texts.size()) {
            throw new IOException("Translation count mismatch");
        }
        return toVtt(sentences, translated);
    }

    // ---------------------------------------------------------------- parsing

    @SuppressWarnings("unchecked")
    static List<Token> parseJson3(String json) {
        List<Token> tokens = new ArrayList<>();
        Object root = MiniJson.parse(json);
        if (!(root instanceof Map)) {
            return tokens;
        }
        Object eventsObj = ((Map<String, Object>) root).get("events");
        if (!(eventsObj instanceof List)) {
            return tokens;
        }

        for (Object evObj : (List<Object>) eventsObj) {
            if (!(evObj instanceof Map)) {
                continue;
            }
            Map<String, Object> ev = (Map<String, Object>) evObj;
            Object segsObj = ev.get("segs");
            if (!(segsObj instanceof List)) {
                continue;
            }
            List<Object> segs = (List<Object>) segsObj;
            long t0 = num(ev.get("tStartMs"));
            long evEnd = t0 + num(ev.get("dDurationMs"));

            for (int j = 0; j < segs.size(); j++) {
                Map<String, Object> seg = asMap(segs.get(j));
                String text = seg != null ? (String) seg.get("utf8") : null;
                if (text == null || text.trim().isEmpty()) {
                    continue;
                }
                long segStart = t0 + num(seg.get("tOffsetMs"));
                long segEnd = evEnd;
                for (int k = j + 1; k < segs.size(); k++) {
                    Map<String, Object> next = asMap(segs.get(k));
                    if (next != null && next.get("tOffsetMs") != null) {
                        segEnd = t0 + num(next.get("tOffsetMs"));
                        break;
                    }
                }
                if (segEnd < segStart) {
                    segEnd = segStart;
                }
                addWords(tokens, text, segStart, segEnd);
            }
        }

        // Stable sort by start, then a word ends when the next one starts (ASR line events overlap)
        Collections.sort(tokens, new Comparator<Token>() {
            @Override
            public int compare(Token a, Token b) {
                return Long.compare(a.start, b.start);
            }
        });
        for (int i = 0; i < tokens.size() - 1; i++) {
            Token t = tokens.get(i);
            long nextStart = tokens.get(i + 1).start;
            if (nextStart > t.start && nextStart < t.end) {
                t.end = nextStart;
            }
            if (t.end < t.start) {
                t.end = t.start;
            }
        }
        return tokens;
    }

    /** Splits a segment into words and spreads the segment time over them by length. */
    private static void addWords(List<Token> tokens, String text, long start, long end) {
        String[] words = text.trim().split("\\s+");
        if (words.length == 1) {
            // ASR word: its segment lasts until the next word or line end, so estimate the spoken length
            // to see real pauses between words
            long spoken = Math.min(WORD_MAX_MS, WORD_BASE_MS + WORD_PER_CHAR_MS * words[0].length());
            tokens.add(new Token(words[0], start, Math.min(end, start + spoken)));
            return;
        }
        int total = 0;
        for (String w : words) {
            total += w.length() + 1;
        }
        long span = end - start;
        int done = 0;
        for (String w : words) {
            long ws = start + span * done / total;
            done += w.length() + 1;
            long we = start + span * done / total;
            tokens.add(new Token(w, ws, we));
        }
    }

    // ---------------------------------------------------------------- sentences

    static List<Sentence> segment(List<Token> tokens) {
        List<Sentence> result = new ArrayList<>();
        if (tokens.isEmpty()) {
            return result;
        }

        int enders = 0;
        for (Token t : tokens) {
            if (endsSentence(t.text)) {
                enders++;
            }
        }
        boolean punctuated = enders * 30 >= tokens.size();
        int maxChars = punctuated ? MAX_CHARS : MAX_CHARS_UNPUNCTUATED;

        List<Token> cur = new ArrayList<>();
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            boolean tag = isTag(t.text);
            if (tag) {
                // [Music], [Applause] etc. are dropped and end the current sentence
                addSentence(result, cur);
                cur = new ArrayList<>();
                continue;
            }
            cur.add(t);

            Token next = i + 1 < tokens.size() ? tokens.get(i + 1) : null;
            long gap = next == null ? Long.MAX_VALUE : next.start - t.end;

            boolean end = next == null
                    || isTag(next.text)
                    || endsSentence(t.text)
                    || gap >= MAX_GAP_MS
                    || (!punctuated && gap >= UNPUNCTUATED_GAP_MS && cur.size() >= 3);

            if (!end && length(cur) >= maxChars) {
                int k = lastClause(cur);
                if (k >= 0) {
                    addSentence(result, cur.subList(0, k + 1));
                    cur = new ArrayList<>(cur.subList(k + 1, cur.size()));
                } else {
                    end = true;
                }
            }

            if (end) {
                addSentence(result, cur);
                cur = new ArrayList<>();
            }
        }
        return result;
    }

    static boolean isTag(String word) {
        return word.length() > 2 && word.charAt(0) == '[' && word.charAt(word.length() - 1) == ']';
    }

    static boolean endsSentence(String word) {
        String w = word;
        while (w.length() > 1 && "\"')]»”’".indexOf(w.charAt(w.length() - 1)) >= 0) {
            w = w.substring(0, w.length() - 1);
        }
        if (w.isEmpty()) {
            return false;
        }
        char c = w.charAt(w.length() - 1);
        if ("?!…。？！".indexOf(c) >= 0) {
            return true;
        }
        if (c != '.') {
            return false;
        }
        String lower = w.toLowerCase(Locale.ROOT);
        for (String a : ABBREVIATIONS) {
            if (lower.equals(a)) {
                return false;
            }
        }
        // "3." in a list or a single initial like "J." is not a sentence end
        return !(lower.length() <= 2);
    }

    /** Last clause break (comma etc.) in the first 2/3 or later part, not at the very end. */
    private static int lastClause(List<Token> cur) {
        for (int k = cur.size() - 2; k >= cur.size() / 3; k--) {
            String w = cur.get(k).text;
            char c = w.charAt(w.length() - 1);
            if (c == ',' || c == ';' || c == ':' || c == '—' || c == '–') {
                return k;
            }
        }
        return -1;
    }

    private static int length(List<Token> cur) {
        int len = 0;
        for (Token t : cur) {
            len += t.text.length() + 1;
        }
        return len;
    }

    /** Adds the tokens as a sentence, without bracketed notes; nothing is added if no text is left. */
    private static void addSentence(List<Sentence> result, List<Token> cur) {
        if (cur.isEmpty()) {
            return;
        }
        Sentence s = toSentence(cur);
        String text = stripNotes(s.text);
        if (!text.isEmpty()) {
            result.add(new Sentence(text, s.start, s.end));
        }
    }

    /** Words that only describe sound (music, singing, applause...). A line made only of these is dropped. */
    private static final java.util.Set<String> NOTE_WORDS = new java.util.HashSet<>(java.util.Arrays.asList(
            "music", "musik", "müzik", "muzik", "instrumental", "enstrümantal", "playing", "plays", "çalıyor", "çalar",
            "singing", "sings", "sing", "song", "şarkı", "şarkılar", "söylüyor", "söyler", "söyleme", "söylemek", "söylüyorlar",
            "applause", "alkış", "alkışlar", "alkışlıyor", "cheering", "cheers", "tezahürat", "laughter", "laughs",
            "laughing", "kahkaha", "kahkahalar", "gülüşmeler", "gülüyor", "and", "ve",
            "silence", "sessizlik", "noise", "gürültü", "inaudible", "anlaşılmıyor", "anlaşılmaz", "indistinct",
            "sighs", "iç", "çeker", "geçirir", "breathing", "nefes", "screams", "screaming", "çığlık", "çığlıklar",
            "bağırıyor", "bağırış", "whistling", "ıslık", "crowd", "kalabalık", "seyirci", "audience", "dinleyiciler",
            "drums", "davul", "guitar", "gitar", "piano", "piyano", "upbeat", "hareketli", "soft", "yumuşak",
            "dramatic", "dramatik", "background", "arka", "plan", "plandaki", "intro", "outro", "sound", "ses", "sesi",
            "sesler", "effects", "efekt", "efektleri", "chuckles", "kıkırdar", "coughs", "öksürür", "öksürük"));

    /** Removes notes like [Music], (laughs), ♪, and lines that only say "Music", "şarkı söylüyor" etc. */
    static String stripNotes(String text) {
        String s = text
                .replaceAll("\\[[^\\]]*\\]|\\([^)]*\\)|\\{[^}]*\\}|\\*[^*]*\\*", " ")   // [Music] (laughs) {sfx} *sighs*
                .replaceAll("[\\[\\](){}*♪♫♬♩🎵🎶]|>>+|&gt;&gt;", " ")                        // leftover marks, >> speaker change
                .replaceAll("(^|[\\s-])\\p{Lu}[\\p{Lu}0-9 .'’-]{1,30}:(?=\\s|$)", " ")           // AHMET: / NARRATOR:
                .replaceAll("^\\s*-\\s+", "")
                .replaceAll("\\s+", " ").trim();
        if (s.isEmpty()) {
            return s;
        }
        String plain = s.toLowerCase(new Locale("tr")).replaceAll("[^\\p{L}\\s]", " ").trim();
        if (plain.isEmpty()) {
            return ""; // only punctuation left
        }
        for (String word : plain.split("\\s+")) {
            if (!NOTE_WORDS.contains(word) && !NOTE_WORDS.contains(word.replace('ı', 'i'))) {
                return s;
            }
        }
        return "";
    }

    private static Sentence toSentence(List<Token> cur) {
        StringBuilder sb = new StringBuilder();
        for (Token t : cur) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(t.text);
        }
        return new Sentence(sb.toString(), cur.get(0).start, cur.get(cur.size() - 1).end);
    }

    // ---------------------------------------------------------------- output

    static String toVtt(List<Sentence> sentences, List<String> translated) {
        StringBuilder vtt = new StringBuilder("WEBVTT\n\n");
        // Keep only cues that have text
        List<Sentence> src = new ArrayList<>();
        List<String> txt = new ArrayList<>();
        for (int i = 0; i < sentences.size(); i++) {
            String t = clean(translated.get(i));
            if (!t.isEmpty()) {
                src.add(sentences.get(i));
                txt.add(t);
            }
        }

        for (int i = 0; i < src.size(); i++) {
            Sentence s = src.get(i);
            String text = txt.get(i);
            long read = Math.max(READ_MIN_MS, Math.min(READ_MAX_MS, READ_BASE_MS + READ_PER_CHAR_MS * text.length()));
            long end = Math.max(s.end, s.start + read);
            if (i + 1 < src.size()) {
                long nextStart = src.get(i + 1).start;
                if (nextStart > s.start) {
                    end = Math.min(end, nextStart); // never overlap the next sentence
                }
            }
            if (end <= s.start) {
                end = s.start + 300;
            }
            vtt.append(time(s.start)).append(" --> ").append(time(end)).append('\n')
                    .append(text).append("\n\n");
        }
        return vtt.toString();
    }

    private static String clean(String text) {
        if (text == null) {
            return "";
        }
        return stripNotes(text).replace("-->", "->")
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replaceAll("\\s+", " ")
                .trim();
    }

    static String time(long ms) {
        long h = ms / 3_600_000;
        long m = ms / 60_000 % 60;
        long s = ms / 1000 % 60;
        long r = ms % 1000;
        return String.format(Locale.ROOT, "%02d:%02d:%02d.%03d", h, m, s, r);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : null;
    }

    private static long num(Object o) {
        return o instanceof Number ? ((Number) o).longValue() : 0;
    }
}
