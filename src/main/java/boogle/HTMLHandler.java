
package boogle;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

public class HTMLHandler {

    // ==========================================
    // 1. 基本設定
    // ==========================================

    private static final int MAX_CHILD_LINKS = 5;

    private static final int MAX_REDIRECTS = 5;

    // 單一文件最大 10 MB
    private static final int MAX_DOWNLOAD_BYTES =
            10 * 1024 * 1024;

    // PDF 最多讀取前 20 頁
    private static final int MAX_PDF_PAGES = 20;

    // 限制快取中單一文件的文字長度
    private static final int MAX_CACHE_PAGE_LENGTH =
            500_000;

    // 網頁快取保留 10 分鐘
    private static final long CACHE_MILLIS =
            10 * 60 * 1000L;

    private static final int MAX_CACHE_SIZE = 300;

    private static final String[] SCHOLARSHIP_LINK_WORDS = {

            // 中文

            "獎學金", "獎助", "助學金",
            "補助", "申請簡章",

            // 英文

            "scholarship", "financial aid",
            "grant", "funding",
            "application guidelines",

            // 日文

            "奨学金", "募集要項",
            "留学生", "給付金",

            // 韓文

            "장학금", "장학생",
            "모집 요강", "지원금"
    };

    private final HttpClient client;

    // 多執行緒共用的網頁快取

    private final Map<String, CachedPage> cache =
            new ConcurrentHashMap<>();

    private record CachedPage(String html, long time) {
    }

    public HTMLHandler() {

        client = HttpClient.newBuilder()

                .version(HttpClient.Version.HTTP_1_1)

                .connectTimeout(
                        Duration.ofSeconds(4)
                )

                // 每次重新導向都由程式自行檢查

                .followRedirects(
                        HttpClient.Redirect.NEVER
                )

                .build();
    }

    // ==========================================
    // 2. 取得網頁或 PDF 內容
    // ==========================================

    public String getHTML(String url)
            throws IOException {

        if (url == null || url.isBlank()) {

            throw new IOException("網址不可為空白");
        }

        CachedPage cached = cache.get(url);

        if (cached != null &&
                System.currentTimeMillis()
                        - cached.time() < CACHE_MILLIS) {

            return cached.html();
        }

        String html = downloadHTML(url);

        // 避免大型文件占用過多快取記憶體

        if (html.length() <= MAX_CACHE_PAGE_LENGTH) {

            synchronized (cache) {

                if (cache.size() >= MAX_CACHE_SIZE) {

                    cache.clear();
                }

                cache.put(
                        url,
                        new CachedPage(
                                html,
                                System.currentTimeMillis()
                        )
                );
            }
        }

        return html;
    }

    // ==========================================
    // 3. 下載 HTML 或 PDF
    // ==========================================

    private String downloadHTML(String url)
            throws IOException {

        try {

            URI currentUri = validatePublicUrl(url);

            for (int i = 0; i <= MAX_REDIRECTS; i++) {

                HttpRequest request =
                        HttpRequest.newBuilder()

                        .uri(currentUri)

                        .timeout(
                                Duration.ofSeconds(6)
                        )

                        .header(
                                "User-Agent",
                                "Mozilla/5.0 (compatible; Boogle/1.0)"
                        )

                        .header(
                                "Accept",
                                "text/html,application/xhtml+xml,"
                                + "application/pdf;q=0.9"
                        )

                        .GET()

                        .build();

                // 使用位元組資料，才能同時處理 HTML 與 PDF

                HttpResponse<InputStream> response =
                        client.send(
                                request,
                                HttpResponse.BodyHandlers
                                        .ofInputStream()
                        );

                try (InputStream body = response.body()) {

                    int status = response.statusCode();

                    // 處理重新導向

                    if (status == 301
                            || status == 302
                            || status == 303
                            || status == 307
                            || status == 308) {

                        String location =
                                response.headers()
                                .firstValue("location")
                                .orElse("");

                        if (location.isBlank()) {

                            throw new IOException(
                                    "重新導向缺少目標網址"
                            );
                        }

                        URI nextUri = currentUri.resolve(
                                encodeNonAscii(
                                        fixEncoding(location)
                                )
                        );

                        // 保留原本 HTTP 轉 HTTPS 的處理方式

                        if ("http".equalsIgnoreCase(
                                nextUri.getScheme())) {

                            nextUri = URI.create(
                                    "https" +
                                    nextUri.toString()
                                            .substring(4)
                            );
                        }

                        // 重新檢查目標網址是否安全

                        currentUri = validatePublicUrl(
                                nextUri.toString()
                        );

                        continue;
                    }

                    if (status != 200) {

                        throw new IOException(
                                "HTTP " + status
                        );
                    }

                    String contentType =
                            response.headers()
                            .firstValue("content-type")
                            .orElse("");

                    String lowerType =
                            contentType.toLowerCase(
                                    Locale.ROOT
                            );

                    // 檢查文件大小

                    long contentLength =
                            response.headers()
                            .firstValueAsLong(
                                    "content-length"
                            )
                            .orElse(-1);

                    if (contentLength > MAX_DOWNLOAD_BYTES) {

                        throw new IOException(
                                "文件超過 10 MB"
                        );
                    }

                    byte[] data = body.readNBytes(
                            MAX_DOWNLOAD_BYTES + 1
                    );

                    if (data.length > MAX_DOWNLOAD_BYTES) {

                        throw new IOException(
                                "文件超過 10 MB"
                        );
                    }

                    // 判斷是否為 PDF

                    if (lowerType.contains("application/pdf")
                            || isPdf(data)) {

                        return convertPdfToHtml(
                                data,
                                currentUri.toString()
                        );
                    }

                    // 排除不支援的文件格式

                    if (!lowerType.isEmpty()
                            && !lowerType.contains("text/html")
                            && !lowerType.contains(
                                    "application/xhtml+xml")) {

                        throw new IOException(
                                "不支援的內容類型：" +
                                contentType
                        );
                    }

                    // 使用 Jsoup 解析 HTML
                    // 自動處理網頁編碼

                    Document document = Jsoup.parse(

                            new java.io.ByteArrayInputStream(data),

                            extractCharset(contentType),

                            currentUri.toString()
                    );

                    // 偵測網站驗證頁面

                    if (isChallengePage(document)) {

                        throw new IOException(
                                "網站要求驗證，改用搜尋摘要"
                        );
                    }

                    if (document.body() == null
                            || document.body().text().isBlank()) {

                        throw new IOException(
                                "網頁沒有可讀取的文字"
                        );
                    }

                    // 保留重新導向後的網址
                    // 讓相對子連結能正確解析

                    document.select("base").remove();

                    document.head()
                            .prependElement("base")
                            .attr(
                                    "href",
                                    currentUri.toString()
                            );

                    return document.outerHtml();
                }
            }

            throw new IOException(
                    "網站重新導向次數過多"
            );

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

            throw new IOException(
                    "網頁讀取被中斷", e
            );

        } catch (IllegalArgumentException e) {

            throw new IOException(
                    "網址或網頁格式錯誤", e
            );

        } catch (IOException e) {

            System.err.println(

                    "[Boogle HTML] 讀取失敗：" +

                    url + " -> " + e.getMessage()
            );

            throw e;
        }
    }

    // ==========================================
    // 4. PDF 文件解析
    // ==========================================

    private boolean isPdf(byte[] data) {

        return data.length >= 5

                && data[0] == '%'

                && data[1] == 'P'

                && data[2] == 'D'

                && data[3] == 'F'

                && data[4] == '-';
    }

    private String convertPdfToHtml(
            byte[] data,
            String url) throws IOException {

        try (PDDocument pdf = Loader.loadPDF(data)) {

            PDFTextStripper stripper =
                    new PDFTextStripper();

            stripper.setSortByPosition(true);

            stripper.setStartPage(1);

            stripper.setEndPage(
                    Math.min(
                            pdf.getNumberOfPages(),
                            MAX_PDF_PAGES
                    )
            );

            String text = stripper.getText(pdf);

            if (text == null || text.isBlank()) {

                throw new IOException(
                        "PDF 沒有可擷取的文字"
                );
            }

            // 嘗試讀取 PDF 文件標題

            String title =
                    pdf.getDocumentInformation()
                            .getTitle();

            if (title == null || title.isBlank()) {

                title = "獎學金 PDF 文件";
            }

            // 將 PDF 文字包裝成 HTML
            // 保持與原本 SearchEngine 的介面相容

            Document document =
                    Document.createShell(url);

            document.title(title);

            document.head()
                    .prependElement("base")
                    .attr("href", url);

            document.body()
                    .appendElement("main")
                    .appendElement("pre")
                    .text(text);

            System.out.println(

                    "[Boogle PDF] 成功讀取：" + url
            );

            System.out.println(

                    "[Boogle PDF] 擷取文字長度：" +
                    text.length()
            );

            return document.outerHtml();
        }
    }

    // ==========================================
    // 5. 網頁編碼
    // ==========================================

    private String extractCharset(
            String contentType) {

        java.util.regex.Matcher matcher =

                java.util.regex.Pattern.compile(

                        "charset\\s*=\\s*[\"']?([^;\\s\"']+)",

                        java.util.regex.Pattern.CASE_INSENSITIVE

                ).matcher(contentType);

        if (matcher.find()) {

            String charset = matcher.group(1);

            try {

                if (java.nio.charset.Charset
                        .isSupported(charset)) {

                    return charset;
                }

            } catch (IllegalArgumentException e) {

                // 無效編碼交由 Jsoup 自動判斷
            }
        }

        return null;
    }

    // ==========================================
    // 6. 網站驗證頁面辨識
    // ==========================================

    private boolean isChallengePage(
            Document document) {

        String title = document.title()
                .toLowerCase(Locale.ROOT);

        String text = document.body().text()
                .toLowerCase(Locale.ROOT);

        if (title.equals("just a moment...")
                || title.equals("client challenge")
                || title.equals("access denied")
                || title.equals("attention required!")) {

            return true;
        }

        // 避免將一般文章提到 CAPTCHA 的情況誤判

        if (text.length() < 2000) {

            return text.contains(
                        "verify you are human"
                    )

                    || text.contains(
                        "checking your browser"
                    )

                    || text.contains(
                        "enable javascript and cookies to continue"
                    )

                    || text.contains(
                        "a required part of this site couldn’t load"
                    )

                    || text.contains(
                        "a required part of this site couldn't load"
                    );
        }

        return false;
    }

    // ==========================================
    // 7. HTML 轉換成純文字
    // ==========================================

    public String extractText(String html) {

        if (html == null || html.isBlank()) {

            return "";
        }

        Document document = Jsoup.parse(html);

        document.select(

                "script, style, noscript, iframe, " +
                "svg, template"

        ).remove();

        return normalizeText(
                document.body().wholeText()
        );
    }

    // ==========================================
    // 7-1. 擷取發布日期
    // ==========================================

    // 很多網站把發布日期放在正文區塊外面
    // （例如標題下方的「2025-09-03 - 作者 - 分類」），
    // extractMainText 不會帶到。這裡另外找發布日期，
    // 用來推算沒寫年份的截止日。
    // 只找「發布」日期，不找「更新」日期，
    // 避免整站改版讓舊公告看起來像新的。

    private static final java.util.regex.Pattern FULL_DATE_IN_TEXT =
            java.util.regex.Pattern.compile(
                    "(?<!\\d)(?:20\\d{2}|1\\d{2})\\s*[年/.-]\\s*" +
                    "\\d{1,2}\\s*[月/.-]\\s*\\d{1,2}(?!\\d)\\s*日?"
            );

    private static final java.util.regex.Pattern JSON_LD_PUBLISHED =
            java.util.regex.Pattern.compile(
                    "\"datePublished\"\\s*:\\s*\"([^\"]{8,40})\""
            );

    public String extractPublishDates(
            String html,
            String title) {

        if (html == null || html.isBlank()) {

            return "";
        }

        Document document = Jsoup.parse(html);

        Set<String> dates = new LinkedHashSet<>();

        // 1. 標準的發布日期標記

        for (Element meta : document.select(
                "meta[property=article:published_time], " +
                "meta[name=pubdate], " +
                "meta[name=publishdate], " +
                "meta[name=date], " +
                "meta[itemprop=datePublished]")) {

            addIsoDate(dates, meta.attr("content"));
        }

        for (Element time : document.select(
                "time[datetime], " +
                "[itemprop=datePublished]")) {

            String value = time.hasAttr("datetime")
                    ? time.attr("datetime")
                    : time.hasAttr("content")
                            ? time.attr("content")
                            : time.text();

            addIsoDate(dates, value);
        }

        java.util.regex.Matcher jsonLd =
                JSON_LD_PUBLISHED.matcher(html);

        while (jsonLd.find()) {

            addIsoDate(dates, jsonLd.group(1));
        }

        // 2. 標題正下方的日期（文章資訊列）

        document.select(
                "script, style, noscript, iframe, " +
                "svg, template, nav, footer, aside"
        ).remove();

        String bodyText = normalizeText(
                document.body().wholeText()
        );

        String titleKey = titleKey(title);

        if (titleKey.length() >= 6) {

            int index = bodyText.indexOf(titleKey);

            while (index >= 0) {

                int start = index + titleKey.length();

                String after = bodyText.substring(
                        start,
                        Math.min(
                                bodyText.length(),
                                start + 150
                        )
                );

                java.util.regex.Matcher matcher =
                        FULL_DATE_IN_TEXT.matcher(after);

                if (matcher.find()) {

                    dates.add(matcher.group().trim());
                }

                index = bodyText.indexOf(
                        titleKey,
                        index + 1
                );
            }
        }

        return String.join(" ", dates);
    }

    // ISO 日期（2025-09-03T10:00:00+08:00）只取日期部分
    private void addIsoDate(
            Set<String> dates,
            String value) {

        if (value == null) {

            return;
        }

        java.util.regex.Matcher matcher =
                FULL_DATE_IN_TEXT.matcher(value.trim());

        if (matcher.find()) {

            dates.add(matcher.group().trim());
        }
    }

    // 標題去掉網站名稱後的前 20 個字，用來在頁面中找標題位置
    private String titleKey(String title) {

        if (title == null) {

            return "";
        }

        String key = title.split(
                "\\s+[|｜]\\s+|\\s+-\\s+"
        )[0].trim();

        return key.length() > 20
                ? key.substring(0, 20)
                : key;
    }

    // ==========================================
    // 8. 擷取主要正文
    // ==========================================

    public String extractMainText(String html) {

        if (html == null || html.isBlank()) {

            return "";
        }

        Document document = Jsoup.parse(html);

        // 先移除不必要的程式及頁面元素

        document.select(

                "script, style, noscript, iframe, " +
                "svg, template, nav, footer, aside, " +
                "[role=navigation], " +
                "[role=banner], " +
                "[role=contentinfo], " +
                ".breadcrumb, .breadcrumbs, " +
                ".cookie-banner, .social-share, " +
                ".advertisement"

        ).remove();

        // 優先尋找主要內容區塊

        Elements candidates = document.select(

                "main, article, [role=main], " +
                "#main-content, #mainContent, " +
                "#content, .article-content, " +
                ".post-content, .entry-content"

        );

        String bestText = "";

        for (Element candidate : candidates) {

            String text = normalizeText(
                    candidate.wholeText()
            );

            if (text.length() > bestText.length()) {

                bestText = text;
            }
        }

        // 找到足夠長的主要正文

        if (bestText.length() >= 80) {

            return bestText;
        }

        // 網站沒有標準正文區塊時，
        // 使用清理過的 body

        document.select("header").remove();

        String bodyText = normalizeText(
                document.body().wholeText()
        );

        if (bodyText.length() >= bestText.length()) {

            return bodyText;
        }

        return bestText;
    }

    // 保留段落換行，避免申請資格與金額全部黏在一起

    private String normalizeText(String text) {

        if (text == null) {

            return "";
        }

        return text

                .replace('\u00A0', ' ')

                .replace("\r\n", "\n")

                .replace('\r', '\n')

                .replaceAll("[\\t\\x0B\\f ]+", " ")

                .replaceAll(" *\\n *", "\n")

                .replaceAll("\\n{3,}", "\n\n")

                .trim();
    }

    // ==========================================
    // 9. 擷取網頁標題
    // ==========================================

    public String extractTitle(String html) {

        if (html == null || html.isBlank()) {

            return "";
        }

        Document document = Jsoup.parse(html);

        String title = document.title().trim();

        if (!title.isEmpty()) {

            return title;
        }

        Element heading = document.selectFirst("h1");

        return heading == null

                ? ""

                : heading.text().trim();
    }

    // ==========================================
    // 10. 擷取相關子網頁
    // ==========================================

    public List<String> extractChildLinks(
            String html,
            String parentUrl) {

        List<String> links = new ArrayList<>();

        Set<String> seen = new LinkedHashSet<>();

        if (html == null || html.isBlank()
                || parentUrl == null) {

            return links;
        }

        try {

            URI parentUri = URI.create(parentUrl);

            String parentHost =
                    normalizeHost(parentUri.getHost());

            if (!"https".equalsIgnoreCase(
                    parentUri.getScheme())
                    || parentHost.isEmpty()) {

                return links;
            }

            Document document = Jsoup.parse(
                    html,
                    parentUrl
            );

            // 使用實際下載後的網址解析相對連結

            URI baseUri = parentUri;

            Element base = document.selectFirst(
                    "base[href]"
            );

            if (base != null) {

                URI candidate = URI.create(
                        base.attr("href")
                );

                if ("https".equalsIgnoreCase(
                        candidate.getScheme())

                        && normalizeHost(
                                candidate.getHost()
                        ).equals(parentHost)) {

                    baseUri = candidate;
                }
            }

            // 避免把父網頁本身當成子網頁

            seen.add(normalizeUrl(parentUri));

            seen.add(normalizeUrl(baseUri));

            // 優先從正文尋找子連結

            Elements anchors = document.select(

                    "main a[href], article a[href], " +
                    "[role=main] a[href], " +
                    "#content a[href], " +
                    ".article-content a[href], " +
                    ".post-content a[href]"
            );

            // 沒有標準正文時使用所有連結

            if (anchors.isEmpty()) {

                anchors = document.select("a[href]");
            }

            for (Element anchor : anchors) {

                if (links.size() >= MAX_CHILD_LINKS) {

                    break;
                }

                String href = anchor.attr("href").trim();

                if (href.isEmpty()
                        || href.startsWith("#")) {

                    continue;
                }

                String lowerHref =
                        href.toLowerCase(Locale.ROOT);

                // 排除分享、分類、標籤等連結

                if (lowerHref.startsWith("javascript:")

                        || lowerHref.startsWith("mailto:")

                        || lowerHref.contains("sharer")

                        || lowerHref.contains("share=")

                        || lowerHref.contains("/feed")

                        || lowerHref.contains("/tag/")

                        || lowerHref.contains("/tags/")

                        || lowerHref.contains("/category/")

                        || lowerHref.contains("/hashtag/")) {

                    continue;
                }

                if (!isScholarshipLink(
                        anchor.text(),
                        href)) {

                    continue;
                }

                try {

                    URI childUri = baseUri.resolve(

                            encodeNonAscii(href)

                    ).normalize();

                    // 只接受 HTTPS

                    if (!"https".equalsIgnoreCase(
                            childUri.getScheme())) {

                        continue;
                    }

                    // 只接受相同網站

                    String childHost =
                            normalizeHost(
                                    childUri.getHost()
                            );

                    if (!parentHost.equals(childHost)) {

                        continue;
                    }

                    if (childUri.getUserInfo() != null

                            || (childUri.getPort() != -1
                                && childUri.getPort() != 443)) {

                        continue;
                    }

                    String path = childUri.getPath();

                    // 保留 PDF，排除其他非文字文件

                    if (path != null

                            && path.toLowerCase(Locale.ROOT)

                            .matches(

                                ".*\\.(zip|rar|7z|docx?|"
                                + "xlsx?|pptx?|jpg|jpeg|"
                                + "png|gif|svg|mp4|mp3|"
                                + "webp|exe)$"

                            )) {

                        continue;
                    }

                    String cleanUrl =
                            removeFragment(
                                    childUri.toString()
                            );

                    String key =
                            normalizeUrl(
                                    URI.create(cleanUrl)
                            );

                    // 使用 Set 避免重複網址

                    if (seen.add(key)) {

                        links.add(cleanUrl);
                    }

                } catch (IllegalArgumentException e) {

                    // 無效子連結直接略過
                }
            }

        } catch (IllegalArgumentException e) {

            // 父網址格式錯誤時回傳空清單
        }

        return links;
    }

    // ==========================================
    // 11. 判斷是否為獎學金相關連結
    // ==========================================

    private boolean isScholarshipLink(
            String linkText,
            String href) {

        String decodedHref;

        try {

            decodedHref = URLDecoder.decode(
                    href,
                    StandardCharsets.UTF_8
            );

        } catch (IllegalArgumentException e) {

            decodedHref = href;
        }

        String target = (

                linkText + " " + decodedHref

        ).toLowerCase(Locale.ROOT);

        for (String word : SCHOLARSHIP_LINK_WORDS) {

            if (target.contains(word)) {

                return true;
            }
        }

        return false;
    }

    // ==========================================
    // 12. 網址正規化與去重
    // ==========================================

    private String normalizeUrl(URI uri) {

        URI normalized = uri.normalize();

        String host =
                normalizeHost(normalized.getHost());

        String path = normalized.getRawPath();

        if (path == null || path.isEmpty()) {

            path = "/";
        }

        // 統一百分比編碼的大小寫

        java.util.regex.Matcher matcher =

                java.util.regex.Pattern
                        .compile("%[0-9a-fA-F]{2}")
                        .matcher(path);

        path = matcher.replaceAll(

                match -> match.group()
                        .toUpperCase(Locale.ROOT)
        );

        // 尾端斜線僅在去重時忽略

        if (path.length() > 1) {

            path = path.replaceAll("/+$", "");
        }

        String query = normalized.getRawQuery();

        // 保留 Query String，
        // 避免不同獎學金公告被錯誤合併

        return "https://" + host + path

                + (query == null ? "" : "?" + query);
    }

    private String removeFragment(String url) {

        int index = url.indexOf('#');

        return index >= 0

                ? url.substring(0, index)

                : url;
    }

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

    // ==========================================
    // 13. 中文及外文網址編碼
    // ==========================================

    private String fixEncoding(String text) {

        // 避免將原本正常的中文網址轉成問號

        if (!StandardCharsets.ISO_8859_1
                .newEncoder().canEncode(text)) {

            return text;
        }

        byte[] bytes = text.getBytes(
                StandardCharsets.ISO_8859_1
        );

        String decoded = new String(
                bytes,
                StandardCharsets.UTF_8
        );

        return decoded.contains("\uFFFD")

                ? text

                : decoded;
    }

    private String encodeNonAscii(String text) {

        StringBuilder result = new StringBuilder();

        for (byte b : text.getBytes(
                StandardCharsets.UTF_8)) {

            int c = b & 0xFF;

            if (c > 0x20 && c < 0x7F) {

                result.append((char) c);

            } else {

                result.append(
                        String.format("%%%02X", c)
                );
            }
        }

        return result.toString();
    }

    // ==========================================
    // 14. 網址安全檢查
    // ==========================================

    private URI validatePublicUrl(String url)
            throws IOException {

        try {

            URI uri = URI.create(
                    encodeNonAscii(url)
            );

            if (!"https".equalsIgnoreCase(
                    uri.getScheme())) {

                throw new IOException(
                        "只允許 HTTPS 網址"
                );
            }

            String host = uri.getHost();

            if (host == null || host.isEmpty()) {

                throw new IOException(
                        "網站名稱無效"
                );
            }

            if (uri.getUserInfo() != null) {

                throw new IOException(
                        "不允許含帳號資訊的網址"
                );
            }

            if (uri.getPort() != -1
                    && uri.getPort() != 443) {

                throw new IOException(
                        "不允許非標準 HTTPS 連接埠"
                );
            }

            String lowerHost =
                    host.toLowerCase(Locale.ROOT);

            if (lowerHost.equals("localhost")

                    || lowerHost.endsWith(".localhost")

                    || lowerHost.endsWith(".local")) {

                throw new IOException(
                        "不允許本機網址"
                );
            }

            // 排除常見私人網路及本機位址

            for (InetAddress address :

                    InetAddress.getAllByName(host)) {

                if (address.isAnyLocalAddress()

                        || address.isLoopbackAddress()

                        || address.isLinkLocalAddress()

                        || address.isSiteLocalAddress()

                        || address.isMulticastAddress()) {

                    throw new IOException(
                            "不允許內部網路位址"
                    );
                }

                byte[] bytes = address.getAddress();

                // IPv6 Unique Local Address

                if (bytes.length == 16

                        && (bytes[0] & 0xFE) == 0xFC) {

                    throw new IOException(
                            "不允許私人 IPv6 位址"
                    );
                }

                // IPv4 Carrier-grade NAT

                if (bytes.length == 4

                        && (bytes[0] & 0xFF) == 100

                        && ((bytes[1] & 0xFF) >= 64)

                        && ((bytes[1] & 0xFF) <= 127)) {

                    throw new IOException(
                            "不允許共享私人網路位址"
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
}
