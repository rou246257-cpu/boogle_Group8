
package boogle;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class HTMLHandler {

    private static final int MAX_CHILD_LINKS = 5;
    private static final int MAX_REDIRECTS = 5;

    // 子連結的文字或網址要包含這些詞，才會往下爬
    private static final String[] SCHOLARSHIP_LINK_WORDS = {
            "獎學金", "獎助", "助學金", "補助",
            "奨学金", "장학금", "scholarship", "financial aid", "grant"
    };

    // 網頁快取：同一個網址 10 分鐘內不重新下載
    private static final long CACHE_MILLIS = 10 * 60 * 1000;
    private static final int MAX_CACHE_SIZE = 300;

    private final HttpClient client;

    // 網址 → 快取的網頁內容（多個執行緒會同時讀寫，所以用 ConcurrentHashMap）
    private final Map<String, CachedPage> cache =
            new ConcurrentHashMap<>();

    private record CachedPage(String html, long time) {
    }

    public HTMLHandler() {

        client = HttpClient.newBuilder()
                // 部分學校網站與 HTTP/2 不相容，統一使用 HTTP/1.1
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(4))
                // 由程式手動檢查每一次重新導向
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    // 取得網頁 HTML，支援 HTTPS 重新導向
    public String getHTML(String url) throws IOException {

        // 先查快取
        CachedPage cached = cache.get(url);
        if (cached != null &&
            System.currentTimeMillis() - cached.time() < CACHE_MILLIS) {
            return cached.html();
        }

        String html = downloadHTML(url);

        // 快取太大時清空，避免占用太多記憶體
        if (cache.size() >= MAX_CACHE_SIZE) {
            cache.clear();
        }
        cache.put(url, new CachedPage(html, System.currentTimeMillis()));

        return html;
    }

    // 實際連線下載網頁
    private String downloadHTML(String url) throws IOException {

        try {

            URI currentUri = validatePublicUrl(url);

            for (int i = 0; i <= MAX_REDIRECTS; i++) {

                HttpRequest request =
                        HttpRequest.newBuilder()
                        .uri(currentUri)
                        .timeout(Duration.ofSeconds(6))
                        .header(
                                "User-Agent",
                                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                                + "AppleWebKit/537.36 Chrome/120.0 Safari/537.36"
                        )
                        .header(
                                "Accept",
                                "text/html,application/xhtml+xml"
                        )
                        .GET()
                        .build();

                HttpResponse<String> response =
                        client.send(
                                request,
                                HttpResponse.BodyHandlers.ofString()
                        );

                int status = response.statusCode();

                // 處理網站重新導向
                if (status == 301 ||
                    status == 302 ||
                    status == 303 ||
                    status == 307 ||
                    status == 308) {

                    String location = response.headers()
                            .firstValue("location")
                            .orElse(null);

                    if (location == null ||
                        location.trim().isEmpty()) {

                        throw new IOException(
                                "網站重新導向，但沒有提供目標網址"
                        );
                    }

                    // 將相對位置轉成完整網址
                    // 中文網址需要先轉碼，否則 URI 會報錯
                    URI nextUri;
                    try {
                        nextUri = currentUri.resolve(
                                encodeNonAscii(fixEncoding(location))
                        );
                    } catch (IllegalArgumentException e) {
                        throw new IOException(
                                "重新導向網址格式錯誤：" + location
                        );
                    }

                    // 網站要求改用沒加密的 http:// 時，換回 https:// 再試
                    // 例如日本留學官方網站 studyinjapan.go.jp
                    if ("http".equalsIgnoreCase(nextUri.getScheme())) {
                        // "http://..." → "https://..."，其他部分不變
                        nextUri = URI.create(
                                "https" + nextUri.toString().substring(4)
                        );
                    }

                    // 每次重新導向都重新檢查網址
                    currentUri = validatePublicUrl(
                            nextUri.toString()
                    );

                    continue;
                }

                // 非成功狀態
                if (status != 200) {

                    throw new IOException(
                            "HTTP " + status +
                            "，網址：" + currentUri
                    );
                }

                String contentType = response.headers()
                        .firstValue("content-type")
                        .orElse("")
                        .toLowerCase(Locale.ROOT);

                // 只處理 HTML
                if (!contentType.isEmpty()
                        && !contentType.contains("text/html")
                        && !contentType.contains(
                                "application/xhtml+xml")) {

                    throw new IOException(
                            "網站回傳非 HTML 內容：" +
                            contentType
                    );
                }

                return response.body();
            }

            throw new IOException(
                    "網站重新導向次數過多"
            );

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

            throw new IOException(
                    "網頁讀取被中斷", e
            );

        } catch (IOException e) {

            // 顯示真正的失敗原因，方便除錯
            System.err.println(
                    "[Boogle HTML] 讀取失敗：" +
                    url + " -> " + e.getMessage()
            );

            throw e;
        }
    }

    // 依連結文字或網址判斷是否和獎學金有關
    private boolean isScholarshipLink(String linkHtml, String href) {

        String linkText = extractText(linkHtml == null ? "" : linkHtml);

        // 網址裡的中文通常是 %E7%8D%8E 這種格式，先轉回中文再比對
        String decodedHref;
        try {
            decodedHref = java.net.URLDecoder.decode(
                    href, java.nio.charset.StandardCharsets.UTF_8
            );
        } catch (IllegalArgumentException e) {
            decodedHref = href;
        }

        String target = (linkText + " " + decodedHref)
                .toLowerCase(Locale.ROOT);

        for (String word : SCHOLARSHIP_LINK_WORDS) {
            if (target.contains(word)) {
                return true;
            }
        }

        return false;
    }

    // 伺服器若直接送出 UTF-8 中文，Java 會讀成亂碼，這裡還原回中文
    private String fixEncoding(String text) {
        byte[] bytes = text.getBytes(
                java.nio.charset.StandardCharsets.ISO_8859_1
        );
        String decoded = new String(
                bytes, java.nio.charset.StandardCharsets.UTF_8
        );
        // 還原失敗就保留原本的字串
        return decoded.contains("\uFFFD") ? text : decoded;
    }

    // 把網址中的中文、空白等字元轉成 %E7%8D%8E 這種格式
    private String encodeNonAscii(String text) {
        StringBuilder sb = new StringBuilder();
        for (byte b : text.getBytes(
                java.nio.charset.StandardCharsets.UTF_8)) {
            int c = b & 0xFF;
            if (c > 0x20 && c < 0x7F) {
                sb.append((char) c);
            } else {
                sb.append(String.format("%%%02X", c));
            }
        }
        return sb.toString();
    }

    // 基本網址安全檢查
    private URI validatePublicUrl(String url)
            throws IOException {

        try {

            URI uri = URI.create(url);

            if (!"https".equalsIgnoreCase(
                    uri.getScheme())) {

                throw new IOException(
                        "只允許 HTTPS 網址"
                );
            }

            String host = uri.getHost();

            if (host == null || host.isEmpty()) {
                throw new IOException("網站名稱無效");
            }

            if (uri.getUserInfo() != null) {
                throw new IOException(
                        "不允許含帳號資訊的網址"
                );
            }

            if (uri.getPort() != -1 &&
                uri.getPort() != 443) {

                throw new IOException(
                        "不允許非標準 HTTPS 連接埠"
                );
            }

            String lowerHost =
                    host.toLowerCase(Locale.ROOT);

            if (lowerHost.equals("localhost") ||
                lowerHost.endsWith(".localhost") ||
                lowerHost.endsWith(".local")) {

                throw new IOException(
                        "不允許本機網址"
                );
            }

            // 避免讀取常見的本機與私人網路位址
            for (InetAddress address :
                    InetAddress.getAllByName(host)) {

                if (address.isAnyLocalAddress() ||
                    address.isLoopbackAddress() ||
                    address.isLinkLocalAddress() ||
                    address.isSiteLocalAddress() ||
                    address.isMulticastAddress()) {

                    throw new IOException(
                            "不允許內部網路位址"
                    );
                }

                // 排除 IPv6 Unique Local Address
                byte[] bytes = address.getAddress();

                if (bytes.length == 16 &&
                    (bytes[0] & 0xfe) == 0xfc) {

                    throw new IOException(
                            "不允許私人 IPv6 位址"
                    );
                }
            }

            return uri;

        } catch (IllegalArgumentException e) {

            throw new IOException(
                    "網址格式錯誤", e
            );
        }
    }

    // 將 HTML 轉換成純文字
    public String extractText(String html) {

        if (html == null || html.isEmpty()) {
            return "";
        }

        String text = html;

        // 先移除 HTML 註解，避免殘留「-->」這類雜訊
        text = text.replaceAll("(?s)<!--.*?-->", " ");

        text = text.replaceAll(
                "(?is)<script\\b[^>]*>.*?</script>",
                " "
        );

        text = text.replaceAll(
                "(?is)<noscript\\b[^>]*>.*?</noscript>",
                " "
        );

        text = text.replaceAll(
                "(?is)<style\\b[^>]*>.*?</style>",
                " "
        );

        text = text.replaceAll(
                "(?is)<[^>]+>",
                " "
        );

        text = text.replaceAll(
                "(?is)<[^>]+>",
                " "
        );

        text = text.replace("&nbsp;", " ");
        text = text.replace("&amp;", "&");
        text = text.replace("&lt;", "<");
        text = text.replace("&gt;", ">");
        text = text.replace("&quot;", "\"");
        text = text.replace("&#39;", "'");

        // 數字形式的特殊符號，例如 &#8211; → –、&#x4E2D; → 中
        text = decodeNumericEntities(text);

        return text.replaceAll(
                "\\s+", " "
        ).trim();
    }

    // 只取主要內容：去掉導覽列、頁首、頁尾、側欄（期中報告 Challenge 1 的做法）
    public String extractMainText(String html) {

        if (html == null || html.isEmpty()) {
            return "";
        }

        String main = html
                .replaceAll("(?s)<!--.*?-->", " ")
                .replaceAll("(?is)<nav\\b[^>]*>.*?</nav>", " ")
                .replaceAll("(?is)<header\\b[^>]*>.*?</header>", " ")
                .replaceAll("(?is)<footer\\b[^>]*>.*?</footer>", " ")
                .replaceAll("(?is)<aside\\b[^>]*>.*?</aside>", " ");

        String text = extractText(main);

        // 去掉之後幾乎沒有內容，代表網站結構特殊，改用完整內容
        if (text.length() < 80) {
            return extractText(html);
        }

        return text;
    }

    private String decodeNumericEntities(String text) {

        Matcher matcher = Pattern
                .compile("&#(x[0-9a-fA-F]+|[0-9]+);")
                .matcher(text);

        StringBuilder sb = new StringBuilder();

        while (matcher.find()) {

            String code = matcher.group(1);
            String replacement;

            try {
                int value = code.startsWith("x")
                        ? Integer.parseInt(code.substring(1), 16)
                        : Integer.parseInt(code);
                replacement = new String(Character.toChars(value));
            } catch (IllegalArgumentException e) {
                replacement = matcher.group();
            }

            matcher.appendReplacement(
                    sb, Matcher.quoteReplacement(replacement)
            );
        }

        matcher.appendTail(sb);
        return sb.toString();
    }

    // 擷取網頁標題
    public String extractTitle(String html) {

        if (html == null || html.isEmpty()) {
            return "";
        }

        Pattern pattern = Pattern.compile(
                "<title[^>]*>(.*?)</title>",
                Pattern.CASE_INSENSITIVE |
                Pattern.DOTALL
        );

        Matcher matcher = pattern.matcher(html);

        if (matcher.find()) {
            // 標題也要轉換 &#8211; 這類符號
            return extractText(matcher.group(1));
        }

        return "";
    }

    // 擷取同一網站的子連結
    public List<String> extractChildLinks(
            String html, String parentUrl) {

        Set<String> links = new LinkedHashSet<>();

        if (html == null ||
            html.isEmpty() ||
            parentUrl == null) {

            return new ArrayList<>(links);
        }

        try {

            URI baseUri = URI.create(parentUrl);

            String baseHost =
                    normalizeHost(baseUri.getHost());

            if (!"https".equalsIgnoreCase(
                    baseUri.getScheme()) ||
                baseHost.isEmpty()) {

                return new ArrayList<>(links);
            }

            // 同時抓出連結網址與連結文字
            Pattern pattern = Pattern.compile(
                    "(?is)<a\\b[^>]*?\\s+href\\s*=\\s*" +
                    "(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))" +
                    "[^>]*>(.*?)</a>"
            );

            Matcher matcher = pattern.matcher(html);

            while (matcher.find() &&
                   links.size() < MAX_CHILD_LINKS) {

                String href = matcher.group(1);

                if (href == null) {
                    href = matcher.group(2);
                }

                if (href == null) {
                    href = matcher.group(3);
                }

                if (href == null ||
                    href.trim().isEmpty()) {
                    continue;
                }

                href = href.trim()
                        .replace("&amp;", "&");

                // 只跟進和獎學金有關的連結（期中報告 Search Tricks 二）
                // 例如「首頁」「新生專區」這類導覽連結會被略過
                if (!isScholarshipLink(matcher.group(4), href)) {
                    continue;
                }

                // 分享按鈕、RSS 這類連結不是內容頁面
                String lowerHref = href.toLowerCase(Locale.ROOT);
                if (lowerHref.contains("share=")
                        || lowerHref.contains("sharer")
                        || lowerHref.contains("/feed")
                        || lowerHref.startsWith("mailto:")
                        || lowerHref.startsWith("javascript:")) {
                    continue;
                }

                try {

                    URI childUri = baseUri
                            .resolve(encodeNonAscii(href))
                            .normalize();

                    // 只收 HTTPS 子頁面
                    if (!"https".equalsIgnoreCase(
                            childUri.getScheme())) {
                        continue;
                    }

                    // 只收相同網站的子連結
                    String childHost =
                            normalizeHost(
                                    childUri.getHost()
                            );

                    if (!baseHost.equals(childHost)) {
                        continue;
                    }

                    if (childUri.getUserInfo() != null ||
                        (childUri.getPort() != -1 &&
                         childUri.getPort() != 443)) {

                        continue;
                    }

                    String path = childUri.getPath();

                    // 排除常見非 HTML 檔案
                    if (path != null &&
                        path.toLowerCase(Locale.ROOT)
                        .matches(
                            ".*\\.(pdf|zip|docx?|xlsx?|pptx?|"
                            + "jpg|jpeg|png|gif|svg|mp4|mp3)$"
                        )) {

                        continue;
                    }

                    String cleanUrl =
                            childUri.toString();

                    int index =
                            cleanUrl.indexOf('#');

                    if (index >= 0) {
                        cleanUrl =
                                cleanUrl.substring(0, index);
                    }

                    if (cleanUrl.equals(parentUrl)) {
                        continue;
                    }

                    links.add(cleanUrl);

                } catch (IllegalArgumentException e) {
                    // 略過無效連結
                }
            }

        } catch (IllegalArgumentException e) {
            // 父網址格式錯誤，回傳空清單
        }

        return new ArrayList<>(links);
    }

    // 統一網站名稱格式
    private String normalizeHost(String host) {

        if (host == null) {
            return "";
        }

        String result =
                host.toLowerCase(Locale.ROOT);

        if (result.startsWith("www.")) {
            result = result.substring(4);
        }

        return result;
    }
}
