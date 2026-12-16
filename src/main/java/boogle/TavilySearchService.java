
package boogle;

import java.net.URI;
import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import jakarta.annotation.PreDestroy;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;
import org.springframework.http.client.SimpleClientHttpRequestFactory;

@Service
public class TavilySearchService {

    @Value("${tavily.apiKey}")
    private String apiKey;

    private final RestTemplate restTemplate;

    // ==========================================
    // 1. 搜尋設定
    // ==========================================

    private static final int MAX_RESULTS = 10;

    private static final int MAX_TOTAL_RESULTS = 16;

    // 一般搜尋完成後，官方搜尋最多額外等待 3 秒
    // （官方搜尋也要求整頁內容，回應較慢，從 1 秒放寬）
    private static final long OFFICIAL_WAIT_MILLIS = 3000;

    private final ExecutorService apiExecutor =
            Executors.newFixedThreadPool(4, task -> {

                Thread thread =
                        new Thread(task, "boogle-tavily");

                thread.setDaemon(true);

                return thread;
            });

    public TavilySearchService() {

        SimpleClientHttpRequestFactory factory =
                new SimpleClientHttpRequestFactory();

        factory.setConnectTimeout(5000);
        factory.setReadTimeout(15000);

        restTemplate = new RestTemplate(factory);
    }

    // 一筆搜尋結果
    public record Result(
            String title,
            String url,
            String content) {
    }

    // 官方網站查詢設定
    private record OfficialSearch(
            String region,
            List<String> domains,
            String extraKeyword) {
    }

    // ==========================================
    // 2. 搜尋獎學金網站
    // ==========================================

    public Map<String, Result> search(String query) {

        Map<String, Result> results =
                new LinkedHashMap<>();

        if (query == null || query.isBlank()) {

            return results;
        }

        if (apiKey == null || apiKey.isBlank()) {

            throw new IllegalStateException(
                    "TAVILY_APIKEY is missing or blank"
            );
        }

        long startTime = System.currentTimeMillis();

        String searchQuery =
                QueryNormalizer.withScholarshipWord(
                        query.trim()
                );

        // 根據關鍵字判斷官方網站搜尋範圍
        OfficialSearch official =
                detectOfficialSearch(query);

        if (official == null) {

            // 無法確認國家時，只執行一般搜尋

            results.putAll(
                    searchOnce(
                            searchQuery,
                            null
                    )
            );

        } else {

            System.out.println(
                    "[Boogle] 官方搜尋地區：" +
                    official.region()
            );

            System.out.println(
                    "[Boogle] 官方搜尋網域：" +
                    official.domains()
            );

            // 一般搜尋與官方搜尋同時執行

            Future<Map<String, Result>> generalFuture =
                    apiExecutor.submit(
                            () -> searchOnce(
                                    searchQuery,
                                    null
                            )
                    );

            Future<Map<String, Result>> officialFuture =
                    apiExecutor.submit(
                            () -> searchOnce(
                                    searchQuery + " " +
                                    official.extraKeyword(),
                                    official.domains()
                            )
                    );

            try {

                // 一般搜尋為主要結果

                results.putAll(generalFuture.get());

                try {

                    // 官方查詢最多額外等待 1 秒

                    Map<String, Result> officialResults =
                            officialFuture.get(
                                    OFFICIAL_WAIT_MILLIS,
                                    TimeUnit.MILLISECONDS
                            );

                    // 合併官方網站結果

                    for (Map.Entry<String, Result> entry
                            : officialResults.entrySet()) {

                        if (results.size()
                                >= MAX_TOTAL_RESULTS) {

                            break;
                        }

                        results.putIfAbsent(
                                entry.getKey(),
                                entry.getValue()
                        );
                    }

                    System.out.println(
                            "[Boogle] 官方網站候選數量：" +
                            officialResults.size()
                    );

                } catch (TimeoutException e) {

                    officialFuture.cancel(true);

                    System.out.println(
                            "[Boogle] 官方查詢逾時，" +
                            "保留一般搜尋結果"
                    );

                } catch (ExecutionException e) {

                    System.err.println(
                            "[Boogle] 官方網站查詢失敗，" +
                            "保留一般搜尋結果"
                    );
                }

            } catch (InterruptedException e) {

                generalFuture.cancel(true);
                officialFuture.cancel(true);

                Thread.currentThread().interrupt();

                throw new RestClientException(
                        "搜尋工作被中斷", e
                );

            } catch (ExecutionException e) {

                officialFuture.cancel(true);

                Throwable cause = e.getCause();

                if (cause instanceof RuntimeException re) {

                    throw re;
                }

                throw new RestClientException(
                        "一般搜尋失敗", cause
                );
            }
        }

        System.out.println(
                "[Boogle] 合併後候選網站數量：" +
                results.size()
        );

        System.out.println(
                "[Boogle] Tavily API 搜尋總耗時：" +
                (System.currentTimeMillis() - startTime) +
                " 毫秒"
        );

        return results;
    }

    // ==========================================
    // 3. 判斷官方網站搜尋地區
    // ==========================================

    private OfficialSearch detectOfficialSearch(
            String query) {

        String text = Normalizer.normalize(
                query,
                Normalizer.Form.NFKC
        ).toLowerCase(Locale.ROOT);

        // ======================================
        // 特定獎學金計畫優先判斷
        // ======================================

        // 日本 JASSO

        if (hasWord(text, "jasso")
                || containsAny(
                        text,
                        "日本學生支援機構",
                        "日本学生支援機構")) {

            return new OfficialSearch(
                    "日本 JASSO",
                    List.of(
                            "jasso.go.jp",
                            "studyinjapan.go.jp",
                            "ac.jp"
                    ),
                    ""
            );
        }

        // 日本 MEXT

        if (hasWord(text, "mext")
                || containsAny(
                        text,
                        "文部科學省",
                        "文部科学省")) {

            return new OfficialSearch(
                    "日本 MEXT",
                    List.of(
                            "mext.go.jp",
                            "studyinjapan.go.jp",
                            "jasso.go.jp",
                            "ac.jp"
                    ),
                    ""
            );
        }

        // 韓國 GKS

        if (hasWord(text, "gks")
                || containsAny(
                        text,
                        "global korea scholarship",
                        "정부초청외국인장학금",
                        "韓國政府獎學金")) {

            return new OfficialSearch(
                    "韓國 GKS",
                    List.of(
                            "studyinkorea.go.kr",
                            "niied.go.kr",
                            "go.kr",
                            "ac.kr"
                    ),
                    ""
            );
        }

        // 英國 Chevening

        if (hasWord(text, "chevening")) {

            return new OfficialSearch(
                    "英國 Chevening",
                    List.of(
                            "chevening.org",
                            "gov.uk",
                            "ac.uk"
                    ),
                    ""
            );
        }

        // 美國 Fulbright

        if (hasWord(text, "fulbright")
                || containsAny(text, "傅爾布萊特")) {

            return new OfficialSearch(
                    "美國 Fulbright",
                    List.of(
                            "fulbright.org.tw",
                            "fulbrightprogram.org",
                            "state.gov",
                            "edu"
                    ),
                    ""
            );
        }

        // 歐盟 Erasmus

        if (hasWord(text, "erasmus")) {

            return new OfficialSearch(
                    "歐盟 Erasmus",
                    List.of(
                            "europa.eu"
                    ),
                    ""
            );
        }

        // ======================================
        // 判斷是否同時提到多個國家
        // ======================================

        boolean japan =
                containsAny(
                        text,
                        "日本", "東京", "大阪",
                        "京都", "留学")
                || hasWord(text, "japan")
                || hasWord(text, "japanese")
                || hasWord(text, "tokyo");

        boolean korea =
                containsAny(
                        text,
                        "韓國", "韩国", "首爾",
                        "한국", "서울")
                || hasWord(text, "korea")
                || hasWord(text, "korean")
                || hasWord(text, "seoul");

        boolean usa =
                containsAny(
                        text,
                        "美國", "美国",
                        "united states")
                || hasWord(text, "usa")
                || hasWord(text, "america")
                || hasWord(text, "american")
                || hasWord(text, "harvard")
                || hasWord(text, "stanford");

        boolean uk =
                containsAny(
                        text,
                        "英國", "英国",
                        "倫敦", "united kingdom")
                || hasWord(text, "uk")
                || hasWord(text, "britain")
                || hasWord(text, "london")
                || hasWord(text, "oxford")
                || hasWord(text, "cambridge");

        boolean taiwan =
                containsAny(
                        text,
                        "台灣", "臺灣", "台湾",
                        "政治大學", "政大",
                        "台灣大學", "臺灣大學",
                        "台大", "臺大",
                        "清華大學", "陽明交通大學",
                        "成功大學",
                        "national chengchi university",
                        "national taiwan university")
                || hasWord(text, "taiwan");

        int regionCount = 0;

        if (japan) regionCount++;
        if (korea) regionCount++;
        if (usa) regionCount++;
        if (uk) regionCount++;
        if (taiwan) regionCount++;

        // 跨國比較不強制限制單一國家

        if (regionCount > 1) {

            return null;
        }

        // ======================================
        // 依國家設定官方網站
        // ======================================

        if (japan) {

            return new OfficialSearch(
                    "日本",
                    List.of(
                            "studyinjapan.go.jp",
                            "jasso.go.jp",
                            "mext.go.jp",
                            "go.jp",
                            "ac.jp"
                    ),
                    ""
            );
        }

        if (korea) {

            return new OfficialSearch(
                    "韓國",
                    List.of(
                            "studyinkorea.go.kr",
                            "niied.go.kr",
                            "go.kr",
                            "ac.kr"
                    ),
                    ""
            );
        }

        if (usa) {

            return new OfficialSearch(
                    "美國",
                    List.of(
                            "educationusa.state.gov",
                            "studentaid.gov",
                            "state.gov",
                            "gov",
                            "edu"
                    ),
                    ""
            );
        }

        if (uk) {

            return new OfficialSearch(
                    "英國",
                    List.of(
                            "study-uk.britishcouncil.org",
                            "chevening.org",
                            "gov.uk",
                            "ac.uk"
                    ),
                    ""
            );
        }

        if (taiwan) {

            return new OfficialSearch(
                    "台灣",
                    List.of(
                            "gov.tw",
                            "edu.tw"
                    ),
                    ""
            );
        }

        // ======================================
        // 無明確國家時，保留原本中文查詢擴展
        // ======================================

        String scholarshipWord =
                QueryNormalizer.scholarshipWordFor(
                        query.trim()
                );

        if ("獎學金".equals(scholarshipWord)) {

            return new OfficialSearch(
                    "台灣（中文預設）",
                    List.of(
                            "gov.tw",
                            "edu.tw"
                    ),
                    "申請"
            );
        }

        return null;
    }

    // ==========================================
    // 4. 關鍵字判斷工具
    // ==========================================

    private boolean containsAny(
            String text,
            String... keywords) {

        for (String keyword : keywords) {

            if (text.contains(
                    keyword.toLowerCase(Locale.ROOT))) {

                return true;
            }
        }

        return false;
    }

    private boolean hasWord(
            String text,
            String word) {

        // 避免將 uk 誤判為其他英文單字的一部分

        return java.util.regex.Pattern.compile(
                "(?<![a-z0-9])" +
                java.util.regex.Pattern.quote(word) +
                "(?![a-z0-9])"
        ).matcher(text).find();
    }

    // ==========================================
    // 5. 送出 Tavily API 搜尋
    // ==========================================

    private Map<String, Result> searchOnce(
            String searchQuery,
            List<String> includeDomains) {

        long startTime = System.currentTimeMillis();

        Map<String, Result> results =
                new LinkedHashMap<>();

        String url = "https://api.tavily.com/search";

        Map<String, Object> request =
                new LinkedHashMap<>();

        request.put("query", searchQuery);

        request.put("max_results", MAX_RESULTS);

        request.put("search_depth", "basic");

        request.put("topic", "general");

        request.put("include_answer", false);

        request.put("include_images", false);

        // 要求整頁內容，網頁讀不到時用來代替摘要

        request.put("include_raw_content", true);

        // 官方搜尋時限制網站網域

        if (includeDomains != null
                && !includeDomains.isEmpty()) {

            request.put(
                    "include_domains",
                    includeDomains
            );
        }

        // 使用 HTTP Header 傳送 API Key

        HttpHeaders headers = new HttpHeaders();

        headers.setContentType(
                MediaType.APPLICATION_JSON
        );

        headers.setBearerAuth(apiKey.trim());

        Map<?, ?> response;

        try {

            response = restTemplate.postForObject(
                    url,
                    new HttpEntity<>(request, headers),
                    Map.class
            );

        } catch (RestClientResponseException e) {

            System.err.println(
                    "[Boogle] Tavily 回應失敗：" +
                    e.getStatusCode()
            );

            throw e;

        } catch (RestClientException e) {

            System.err.println(
                    "[Boogle] Tavily 連線失敗：" +
                    e.getClass().getSimpleName()
            );

            throw e;
        }

        // 確認 API 有回傳結果

        if (response == null
                || !(response.get("results")
                        instanceof List<?>)) {

            return results;
        }

        List<?> items =
                (List<?>) response.get("results");

        // ======================================
        // 6. 解析 Tavily 搜尋結果
        // ======================================

        for (Object item : items) {

            if (!(item instanceof Map<?, ?>)) {

                continue;
            }

            Map<?, ?> result =
                    (Map<?, ?>) item;

            Object titleObject =
                    result.get("title");

            Object urlObject =
                    result.get("url");

            if (titleObject == null
                    || urlObject == null) {

                continue;
            }

            String title =
                    titleObject.toString().trim();

            String link =
                    urlObject.toString().trim();

            if (title.isEmpty()
                    || link.isEmpty()) {

                continue;
            }

            // 驗證網址格式

            try {

                URI uri = URI.create(link);

                if (!"https".equalsIgnoreCase(
                        uri.getScheme())

                        || uri.getHost() == null

                        || uri.getUserInfo() != null

                        || (uri.getPort() != -1
                            && uri.getPort() != 443)) {

                    continue;
                }

            } catch (IllegalArgumentException e) {

                continue;
            }

            // 保留 Tavily 搜尋摘要

            Object contentObject =
                    result.get("content");

            String content =
                    contentObject == null
                            ? ""
                            : contentObject.toString().trim();

            // 有整頁內容時優先使用，比摘要完整（例如包含發布日期）

            Object rawContentObject =
                    result.get("raw_content");

            if (rawContentObject != null
                    && !rawContentObject.toString().isBlank()) {

                content = rawContentObject.toString().trim();
            }

            // 不使用 Tavily 分數預先過濾
            // 保留 Boogle 自行評分的設計

            results.putIfAbsent(
                    link,
                    new Result(
                            title,
                            link,
                            content
                    )
            );
        }

        System.out.println(
                "[Boogle] 搜尋關鍵字：" +
                searchQuery
        );

        System.out.println(
                "[Boogle] Tavily 候選網站數量：" +
                results.size() +
                (includeDomains == null
                        ? ""
                        : "（只搜 " + includeDomains + "）")
        );

        System.out.println(
                "[Boogle] 單次 API 查詢耗時：" +
                (System.currentTimeMillis() - startTime) +
                " 毫秒"
        );

        return results;
    }

    // ==========================================
    // 7. 關閉執行緒池
    // ==========================================

    @PreDestroy
    public void shutdown() {

        apiExecutor.shutdownNow();
    }
}
