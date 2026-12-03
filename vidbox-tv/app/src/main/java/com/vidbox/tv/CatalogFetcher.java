package com.vidbox.tv;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.GZIPInputStream;

/**
 * Fetches ONLY the lightweight Next.js RSC title/poster data from Vidbox (~45 KB gzipped)
 * and caches a compact ~28 KB catalog.json on device so the local TV UI boots in < 150 ms.
 */
final class CatalogFetcher {

    private static final String CACHE_FILE = "vidbox_catalog_v1.json";

    private static final String[][] ROW_MARKERS = new String[][]{
            {"Featured Today", "\"trendingDay\":["},
            {"Now Playing", "\"home-now-playing-prev\",\"navNextId\":\"home-now-playing-next\",\"shows\":["},
            {"Trending Movies", "\"home-movies-prev\",\"navNextId\":\"home-movies-next\",\"shows\":["},
            {"Trending TV Shows", "\"home-tv-prev\",\"navNextId\":\"home-tv-next\",\"shows\":["},
            {"Netflix", "\"home-netflix-prev\",\"navNextId\":\"home-netflix-next\",\"shows\":["},
            {"Prime Video", "\"home-prime-prev\",\"navNextId\":\"home-prime-next\",\"shows\":["},
            {"Apple TV+", "\"home-apple-prev\",\"navNextId\":\"home-apple-next\",\"shows\":["},
            {"Disney+", "\"home-disney-prev\",\"navNextId\":\"home-disney-next\",\"shows\":["},
            {"Indian Cinema", "\"home-indian-prev\",\"navNextId\":\"home-indian-next\",\"shows\":["},
            {"Max", "\"home-max-prev\",\"navNextId\":\"home-max-next\",\"shows\":["}
    };

    static final class Result {
        final String catalogJson;
        final String resolvedOrigin;

        Result(String catalogJson, String resolvedOrigin) {
            this.catalogJson = catalogJson;
            this.resolvedOrigin = resolvedOrigin;
        }
    }

    static String readCache(Context ctx) {
        File f = new File(ctx.getFilesDir(), CACHE_FILE);
        if (!f.exists() || f.length() == 0) return null;
        try (FileInputStream in = new FileInputStream(f);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    static void writeCache(Context ctx, String json) {
        if (json == null || json.isEmpty()) return;
        File f = new File(ctx.getFilesDir(), CACHE_FILE);
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(json.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) { }
    }

    static Result fetchFresh(String siteUrl, String userAgent) throws Exception {
        String current = siteUrl;
        HttpURLConnection conn = null;
        // Follow up to 4 redirects manually so we capture the final mirror origin (e.g. vidbox.wtf)
        for (int hops = 0; hops < 4; hops++) {
            URL u = new URL(current);
            conn = (HttpURLConnection) u.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(10000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", userAgent);
            conn.setRequestProperty("RSC", "1");
            conn.setRequestProperty("Accept", "*/*");
            conn.setRequestProperty("Accept-Encoding", "gzip");

            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) break;
                current = new URL(u, loc).toString();
                continue;
            }
            break;
        }

        if (conn == null) throw new Exception("Connection failed");
        try {
            int code = conn.getResponseCode();
            if (code != 200) throw new Exception("HTTP " + code);

            InputStream in = conn.getInputStream();
            String enc = conn.getContentEncoding();
            if (enc != null && enc.toLowerCase(Locale.US).contains("gzip")) {
                in = new GZIPInputStream(in);
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) {
                baos.write(buf, 0, n);
                if (baos.size() > 2500000) break;
            }
            in.close();
            String rsc = new String(baos.toByteArray(), StandardCharsets.UTF_8);

            Uri finalUri = Uri.parse(current);
            String origin = finalUri.getScheme() + "://" + finalUri.getHost();

            String parsedJson = parseRscToCompactJson(rsc, origin);
            if (parsedJson == null) throw new Exception("No titles found in mirror response");
            return new Result(parsedJson, origin);
        } finally {
            conn.disconnect();
        }
    }

    private static String parseRscToCompactJson(String rsc, String origin) throws Exception {
        JSONArray rowsOut = new JSONArray();
        for (String[] spec : ROW_MARKERS) {
            String rowTitle = spec[0];
            String marker = spec[1];
            String arrStr = extractBalancedArray(rsc, marker);
            if (arrStr == null) continue;

            JSONArray rawArr;
            try {
                rawArr = new JSONArray(arrStr);
            } catch (Exception e) {
                continue;
            }

            JSONArray cleanItems = new JSONArray();
            int count = Math.min(rawArr.length(), 20);
            for (int i = 0; i < count; i++) {
                JSONObject o = rawArr.optJSONObject(i);
                if (o == null) continue;
                int id = o.optInt("id", 0);
                if (id <= 0) continue;

                String title = o.optString("title", "");
                if (title.isEmpty()) title = o.optString("name", "");
                if (title.isEmpty()) continue;

                String mediaType = o.optString("media_type", "");
                if (!"movie".equals(mediaType) && !"tv".equals(mediaType)) {
                    if (o.has("first_air_date") || (o.has("name") && !o.has("title"))) {
                        mediaType = "tv";
                    } else {
                        mediaType = "movie";
                    }
                }

                String date = o.optString("release_date", "");
                if (date.isEmpty()) date = o.optString("first_air_date", "");
                String year = date.length() >= 4 ? date.substring(0, 4) : "";

                String overview = o.optString("overview", "");
                if (overview.length() > 220) overview = overview.substring(0, 217) + "...";

                JSONObject item = new JSONObject();
                item.put("id", id);
                item.put("title", title);
                item.put("type", mediaType);
                item.put("poster", o.optString("poster_path", ""));
                item.put("backdrop", o.optString("backdrop_path", ""));
                item.put("logo", o.optString("logo_path", ""));
                item.put("rating", Math.round(o.optDouble("vote_average", 0.0) * 10.0) / 10.0);
                item.put("year", year);
                item.put("overview", overview);
                cleanItems.put(item);
            }

            if (cleanItems.length() > 0) {
                JSONObject rowObj = new JSONObject();
                rowObj.put("title", rowTitle);
                rowObj.put("items", cleanItems);
                rowsOut.put(rowObj);
            }
        }

        if (rowsOut.length() == 0) return null;

        JSONObject root = new JSONObject();
        root.put("origin", origin);
        root.put("updatedAt", System.currentTimeMillis());
        root.put("rows", rowsOut);
        return root.toString();
    }

    private static String extractBalancedArray(String text, String marker) {
        int idx = text.indexOf(marker);
        if (idx < 0) return null;
        int start = text.indexOf('[', idx + marker.length() - 1);
        if (start < 0) return null;

        int depth = 0;
        boolean inStr = false;
        boolean esc = false;
        int len = text.length();
        for (int i = start; i < len; i++) {
            char ch = text.charAt(i);
            if (inStr) {
                if (esc) esc = false;
                else if (ch == '\\') esc = true;
                else if (ch == '"') inStr = false;
            } else {
                if (ch == '"') inStr = true;
                else if (ch == '[') depth++;
                else if (ch == ']') {
                    depth--;
                    if (depth == 0) return text.substring(start, i + 1);
                }
            }
        }
        return null;
    }
}
