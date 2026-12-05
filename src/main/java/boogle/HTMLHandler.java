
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
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class HTMLHandler {

    private static final int MAX_CHILD_LINKS = 5;
    private static final int MAX_REDIRECTS = 5;

    private final HttpClient client;

    public HTMLHandler() {

        client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                // 由程式手動檢查每一次重新導向
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    // 取得網頁 HTML，支援 HTTPS 重新導向
    public String getHTML(String url) throws IOException {

        try {

            URI currentUri = validatePublicUrl(url);

            for (int i = 0; i <= MAX_REDIRECTS; i++) {

                HttpRequest request =
                        HttpRequest.newBuilder()
                        .uri(currentUri)
                        .timeout(Duration.ofSeconds(10))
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
                    URI nextUri =
                            currentUri.resolve(location);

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

        text = text.replaceAll(
                "(?is)<script\\b[^>]*>.*?</script>",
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

        return text.replaceAll(
                "\\s+", " "
        ).trim();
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
            return matcher.group(1).trim();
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

            Pattern pattern = Pattern.compile(
                    "(?is)<a\\b[^>]*?\\s+href\\s*=\\s*" +
                    "(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))"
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

                try {

                    URI childUri = baseUri
                            .resolve(href)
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
