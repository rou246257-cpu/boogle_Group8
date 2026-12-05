
package boogle;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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

    // 每次最多取得 10 筆候選網站
    private static final int MAX_RESULTS = 10;

    // 建立 Tavily 搜尋服務
    public TavilySearchService() {

        SimpleClientHttpRequestFactory factory =
                new SimpleClientHttpRequestFactory();

        // 設定 API 連線逾時
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(15000);

        restTemplate = new RestTemplate(factory);
    }

    // 搜尋獎學金網站
    public Map<String, String> search(String query) {

        Map<String, String> results =
                new LinkedHashMap<>();

        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new IllegalStateException(
                    "TAVILY_APIKEY is missing or blank"
            );
        }

        // 避免空白搜尋
        if (query == null || query.trim().isEmpty()) {
            return results;
        }

        String searchQuery = query.trim();

        // 確認是否已包含獎學金相關關鍵字
        String lowerQuery =
                searchQuery.toLowerCase(Locale.ROOT);

        boolean isScholarshipQuery =
                searchQuery.contains("獎學金") ||
                searchQuery.contains("獎助學金") ||
                searchQuery.contains("助學金") ||
                lowerQuery.contains("scholarship");

        // 一般關鍵字自動補上獎學金
        if (!isScholarshipQuery) {
            searchQuery += " 獎學金";
        }

        // Tavily API 網址
        String url = "https://api.tavily.com/search";

        // 建立 API 請求
        Map<String, Object> request =
                new LinkedHashMap<>();

        request.put("api_key", apiKey.trim());
        request.put("query", searchQuery);

        // 擴大候選搜尋結果
        request.put("max_results", MAX_RESULTS);

        // 使用一般搜尋模式
        request.put("search_depth", "basic");
        request.put("topic", "general");

        // 不需要 Tavily 產生 AI 答案
        request.put("include_answer", false);
        request.put("include_images", false);

        // 呼叫 Tavily API
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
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
                    e.getStatusCode() + " " +
                    e.getResponseBodyAsString()
            );
            throw e;
        } catch (RestClientException e) {
            System.err.println(
                    "[Boogle] Tavily 連線失敗：" +
                    e.getMessage()
            );
            throw e;
        }

        if (response == null ||
                !(response.get("results") instanceof List<?>)) {

            return results;
        }

        List<?> items =
                (List<?>) response.get("results");

        // 解析 Tavily 搜尋結果
        for (Object item : items) {

            if (!(item instanceof Map<?, ?>)) {
                continue;
            }

            Map<?, ?> result =
                    (Map<?, ?>) item;

            Object titleObject = result.get("title");
            Object urlObject = result.get("url");

            if (titleObject == null || urlObject == null) {
                continue;
            }

            String title =
                    titleObject.toString().trim();

            String link =
                    urlObject.toString().trim();

            if (title.isEmpty() || link.isEmpty()) {
                continue;
            }

            // 驗證搜尋結果網址格式
            try {

                URI uri = URI.create(link);

                if (!"https".equalsIgnoreCase(uri.getScheme())
                        || uri.getHost() == null) {

                    continue;
                }

            } catch (IllegalArgumentException e) {

                continue;
            }

            // 不再使用 Tavily score >= 0.5
            // 讓 Boogle 的 Scorer 自行評分
            results.put(title, link);
        }

        // 顯示候選網站數量，方便測試
        System.out.println(
                "[Boogle] 搜尋關鍵字：" + searchQuery
        );

        System.out.println(
                "[Boogle] Tavily 候選網站數量：" +
                results.size()
        );

        return results;
    }
}
