
package boogle;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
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

    // 兩個查詢合併後最多保留幾筆
    private static final int MAX_TOTAL_RESULTS = 16;

    // 建立 Tavily 搜尋服務
    public TavilySearchService() {

        SimpleClientHttpRequestFactory factory =
                new SimpleClientHttpRequestFactory();

        // 設定 API 連線逾時
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(15000);

        restTemplate = new RestTemplate(factory);
    }

    // 一筆搜尋結果：標題、網址，以及 Tavily 提供的內容摘要
    public record Result(String title, String url, String content) {
    }

    // 搜尋獎學金網站（網址 → 搜尋結果）
    public Map<String, Result> search(String query) {

        Map<String, Result> results =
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

        // 一般關鍵字自動補上獎學金（依語言補中文、日文、韓文或英文）
        String searchQuery =
                QueryNormalizer.withScholarshipWord(query.trim());

        // 查詢 1：一般搜尋
        results.putAll(searchOnce(searchQuery, null));

        // 查詢 2（中文關鍵字）：只搜政府機關與學校網站（期中報告 Search Tricks 一：查詢擴展）
        // 讓縣市政府、學校的正式公告比較容易出現在候選結果中
        if ("獎學金".equals(
                QueryNormalizer.scholarshipWordFor(query.trim()))) {

            try {

                Map<String, Result> official = searchOnce(
                        searchQuery + " 申請",
                        List.of("gov.tw", "edu.tw")
                );

                for (Map.Entry<String, Result> entry
                        : official.entrySet()) {

                    if (results.size() >= MAX_TOTAL_RESULTS) {
                        break;
                    }

                    // 網址重複的不加
                    results.putIfAbsent(
                            entry.getKey(), entry.getValue()
                    );
                }

            } catch (RestClientException e) {

                // 第二個查詢失敗時，只用第一個查詢的結果
                System.err.println(
                        "[Boogle] 官方網站查詢失敗，略過：" +
                        e.getMessage()
                );
            }
        }

        System.out.println(
                "[Boogle] 合併後候選網站數量：" + results.size()
        );

        return results;
    }

    // 送出一次 Tavily 搜尋；includeDomains 為 null 時不限制網站
    private Map<String, Result> searchOnce(
            String searchQuery, List<String> includeDomains) {

        Map<String, Result> results =
                new LinkedHashMap<>();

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

        // 只搜尋指定網站（例如 gov.tw、edu.tw 與其子網域）
        if (includeDomains != null && !includeDomains.isEmpty()) {
            request.put("include_domains", includeDomains);
        }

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
            // Tavily 會附上網頁內容摘要（PDF 也有），網頁讀不到時可以用
            Object contentObject = result.get("content");
            String content = contentObject == null
                    ? "" : contentObject.toString().trim();

            results.putIfAbsent(link, new Result(title, link, content));
        }

        // 顯示候選網站數量，方便測試
        System.out.println(
                "[Boogle] 搜尋關鍵字：" + searchQuery
        );

        System.out.println(
                "[Boogle] Tavily 候選網站數量：" +
                results.size() +
                (includeDomains == null ? "" : "（只搜 " + includeDomains + "）")
        );

        return results;
    }
}
