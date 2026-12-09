package com.liskovsoft.smartyoutubetv2.common.exoplayer.other;

import android.net.Uri;
import android.util.Log;
import androidx.annotation.Nullable;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.DataSpec;
import com.google.android.exoplayer2.upstream.TransferListener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * MOD: serves YouTube auto-translated subtitles (timedtext URLs with "tlang") from
 * {@link TranscriptSubs}: the original transcript is split into sentences and translated with
 * Google Translate. Every other request goes to the normal data source. If anything fails,
 * YouTube's own translation is used, so subtitles never disappear.
 */
public final class TranscriptDataSource implements DataSource {
    private static final String TAG = "TranscriptSubs";
    private static final int CACHE_SIZE = 8;
    private static final Map<String, byte[]> sCache = new LinkedHashMap<String, byte[]>(CACHE_SIZE, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
            return size() > CACHE_SIZE;
        }
    };
    // Translations run here, not on the player's loader thread: the player may cancel and retry
    // a slow subtitle load, and a retry must join the running job instead of starting over.
    private static final ExecutorService sWorker = Executors.newFixedThreadPool(2);
    private static final Map<String, Future<byte[]>> sPending = new HashMap<>();

    public static final class Factory implements DataSource.Factory {
        private final DataSource.Factory mUpstream;

        public Factory(DataSource.Factory upstream) {
            mUpstream = upstream;
        }

        @Override
        public DataSource createDataSource() {
            return new TranscriptDataSource(mUpstream);
        }
    }

    private final DataSource.Factory mUpstreamFactory;
    private final DataSource mUpstream;
    private boolean mDelegated;
    private byte[] mData;
    private int mPos;
    private int mEnd;
    private Uri mUri;

    private TranscriptDataSource(DataSource.Factory upstreamFactory) {
        mUpstreamFactory = upstreamFactory;
        mUpstream = upstreamFactory.createDataSource();
    }

    @Override
    public void addTransferListener(TransferListener transferListener) {
        mUpstream.addTransferListener(transferListener);
    }

    @Override
    public long open(DataSpec dataSpec) throws IOException {
        Uri uri = dataSpec.uri;
        String targetLang = getTargetLang(uri);
        mDelegated = false;
        byte[] vtt = targetLang != null ? getTranslatedVtt(uri, targetLang) : null; // may throw InterruptedIOException (load canceled)

        if (vtt == null) {
            mDelegated = true;
            return mUpstream.open(dataSpec);
        }

        mDelegated = false;
        mUri = uri;
        mData = vtt;
        mPos = (int) Math.min(dataSpec.position, vtt.length);
        long length = dataSpec.length == C.LENGTH_UNSET ? vtt.length - mPos : Math.min(dataSpec.length, vtt.length - mPos);
        mEnd = mPos + (int) length;
        return length;
    }

    @Override
    public int read(byte[] buffer, int offset, int readLength) throws IOException {
        if (mDelegated) {
            return mUpstream.read(buffer, offset, readLength);
        }
        if (readLength == 0) {
            return 0;
        }
        if (mData == null || mPos >= mEnd) {
            return C.RESULT_END_OF_INPUT;
        }
        int n = Math.min(readLength, mEnd - mPos);
        System.arraycopy(mData, mPos, buffer, offset, n);
        mPos += n;
        return n;
    }

    @Nullable
    @Override
    public Uri getUri() {
        return mDelegated ? mUpstream.getUri() : mUri;
    }

    @Override
    public Map<String, List<String>> getResponseHeaders() {
        return mDelegated ? mUpstream.getResponseHeaders() : Collections.<String, List<String>>emptyMap();
    }

    @Override
    public void close() throws IOException {
        if (mDelegated) {
            mDelegated = false;
            mUpstream.close();
        }
        mData = null;
        mUri = null;
    }

    /** @return target language if this is a YouTube auto-translated subtitle request */
    @Nullable
    private static String getTargetLang(Uri uri) {
        if (uri == null || uri.getPath() == null || !uri.getPath().contains("/api/timedtext") || uri.isOpaque()) {
            return null;
        }
        String tlang = uri.getQueryParameter("tlang");
        return tlang != null && !tlang.isEmpty() ? tlang : null;
    }

    @Nullable
    private byte[] getTranslatedVtt(Uri uri, String targetLang) throws InterruptedIOException {
        final String key = uri.getQueryParameter("v") + "|" + uri.getQueryParameter("lang") + "|"
                + uri.getQueryParameter("kind") + "|" + targetLang;
        Future<byte[]> job;
        synchronized (sCache) {
            byte[] cached = sCache.get(key);
            if (cached != null) {
                return cached;
            }
            job = sPending.get(key);
            if (job == null) {
                final Uri source = buildTranscriptUri(uri);
                final DataSource.Factory factory = mUpstreamFactory;
                job = sWorker.submit(() -> {
                    long start = System.currentTimeMillis();
                    String json3 = download(factory, source);
                    byte[] vtt = TranscriptSubs.build(json3, targetLang, GoogleTranslator.INSTANCE).getBytes("UTF-8");
                    synchronized (sCache) {
                        sCache.put(key, vtt);
                        sPending.remove(key);
                    }
                    Log.d(TAG, "Translated subs ready in " + (System.currentTimeMillis() - start) + " ms");
                    return vtt;
                });
                sPending.put(key, job);
            }
        }

        try {
            return job.get();
        } catch (InterruptedException e) {
            // The player canceled this load; the job keeps running for the next attempt
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Subtitle load canceled");
        } catch (ExecutionException e) {
            synchronized (sCache) {
                sPending.remove(key);
            }
            Log.e(TAG, "Falling back to YouTube translation: " + e.getCause());
            return null;
        }
    }

    /** Same track without translation, in json3 format (has word timings). */
    private static Uri buildTranscriptUri(Uri uri) {
        Uri.Builder builder = uri.buildUpon().clearQuery();
        for (String name : uri.getQueryParameterNames()) {
            if ("tlang".equals(name) || "fmt".equals(name)) {
                continue;
            }
            for (String value : uri.getQueryParameters(name)) {
                builder.appendQueryParameter(name, value);
            }
        }
        builder.appendQueryParameter("fmt", "json3");
        return builder.build();
    }

    private static String download(DataSource.Factory factory, Uri uri) throws IOException {
        DataSource source = factory.createDataSource();
        try {
            source.open(new DataSpec(uri));
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = source.read(buf, 0, buf.length)) != C.RESULT_END_OF_INPUT) {
                bos.write(buf, 0, n);
            }
            return bos.toString("UTF-8");
        } finally {
            source.close();
        }
    }
}
