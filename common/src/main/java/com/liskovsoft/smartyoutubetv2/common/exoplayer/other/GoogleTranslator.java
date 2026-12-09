package com.liskovsoft.smartyoutubetv2.common.exoplayer.other;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * MOD: Google Translate (free "gtx" endpoint, no API key).<br/>
 * Lines are sent in batches joined by newlines; if a batch comes back with a different
 * line count, its lines are translated one by one.
 */
public final class GoogleTranslator implements TranscriptSubs.Translator {
    public static final GoogleTranslator INSTANCE = new GoogleTranslator();

    private static final String ENDPOINT = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&dt=t&tl=";
    private static final int BATCH_CHARS = 4_500;
    private static final int THREADS = 8;
    private static final int TIMEOUT_MS = 15_000;

    @Override
    public List<String> translate(List<String> lines, final String targetLang) throws IOException {
        List<List<String>> batches = new ArrayList<>();
        List<String> batch = new ArrayList<>();
        int chars = 0;
        for (String line : lines) {
            String l = line.replace('\n', ' ');
            if (!batch.isEmpty() && chars + l.length() + 1 > BATCH_CHARS) {
                batches.add(batch);
                batch = new ArrayList<>();
                chars = 0;
            }
            batch.add(l);
            chars += l.length() + 1;
        }
        if (!batch.isEmpty()) {
            batches.add(batch);
        }

        ExecutorService pool = Executors.newFixedThreadPool(Math.min(THREADS, Math.max(1, batches.size())));
        try {
            List<Future<List<String>>> futures = new ArrayList<>();
            for (final List<String> b : batches) {
                futures.add(pool.submit(() -> translateBatch(b, targetLang)));
            }
            List<String> result = new ArrayList<>();
            for (Future<List<String>> f : futures) {
                result.addAll(f.get());
            }
            return result;
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw cause instanceof IOException ? (IOException) cause : new IOException(cause);
        } finally {
            pool.shutdownNow();
        }
    }

    private List<String> translateBatch(List<String> batch, String targetLang) throws IOException {
        StringBuilder joined = new StringBuilder();
        for (String l : batch) {
            if (joined.length() > 0) {
                joined.append('\n');
            }
            joined.append(l);
        }
        String[] out = request(joined.toString(), targetLang).split("\n", -1);
        if (out.length == batch.size()) {
            List<String> result = new ArrayList<>();
            for (String o : out) {
                result.add(o.trim());
            }
            return result;
        }
        // Line count changed: translate each line alone
        List<String> result = new ArrayList<>();
        for (String l : batch) {
            result.add(request(l, targetLang).replace('\n', ' ').trim());
        }
        return result;
    }

    /** @return translated text (all returned segments joined) */
    @SuppressWarnings("unchecked")
    static String request(String text, String targetLang) throws IOException {
        URL url = new URL(ENDPOINT + URLEncoder.encode(targetLang, "UTF-8"));
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0");
            byte[] body = ("q=" + URLEncoder.encode(text, "UTF-8")).getBytes("UTF-8");
            OutputStream os = conn.getOutputStream();
            os.write(body);
            os.close();

            int code = conn.getResponseCode();
            if (code != 200) {
                throw new IOException("Google Translate HTTP " + code);
            }
            String json = readAll(conn.getInputStream());
            return parseResponse(json);
        } finally {
            conn.disconnect();
        }
    }

    @SuppressWarnings("unchecked")
    static String parseResponse(String json) throws IOException {
        Object root = MiniJson.parse(json);
        if (!(root instanceof List) || ((List<Object>) root).isEmpty() || !(((List<Object>) root).get(0) instanceof List)) {
            throw new IOException("Unexpected Google Translate response");
        }
        StringBuilder sb = new StringBuilder();
        for (Object seg : (List<Object>) ((List<Object>) root).get(0)) {
            if (seg instanceof List && !((List<Object>) seg).isEmpty() && ((List<Object>) seg).get(0) instanceof String) {
                sb.append((String) ((List<Object>) seg).get(0));
            }
        }
        return sb.toString();
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            bos.write(buf, 0, n);
        }
        in.close();
        return bos.toString("UTF-8");
    }
}
