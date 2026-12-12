
package boogle;

import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestClientException;

@Controller
public class SearchController {

    private final SearchEngine searchEngine;

    public SearchController(SearchEngine searchEngine) {
        this.searchEngine = searchEngine;
    }

    @GetMapping("/")
    public String home() {
        return "index";
    }

    @GetMapping("/search")
    public String search(
            @RequestParam(defaultValue = "") String query,
            Model model) {

        // 整理輸入：全形轉半形、多餘空白、過長輸入
        String cleanQuery = QueryNormalizer.normalize(query);

        // 搜尋框顯示整理後的關鍵字
        model.addAttribute(
                "query",
                cleanQuery.isEmpty() ? query : cleanQuery
        );

        // 檢查是否輸入關鍵字
        if (query == null || query.trim().isEmpty()) {

            model.addAttribute(
                    "error",
                    "請輸入搜尋關鍵字。"
            );

            return "index";
        }

        // 只有符號、沒有任何文字或數字
        if (cleanQuery.isEmpty()) {

            model.addAttribute(
                    "error",
                    "請輸入有效的關鍵字，例如「日本」「研究所」或「Japan」。"
            );

            return "index";
        }

        query = cleanQuery;

        // Google 比較連結
        model.addAttribute(
                "googleQuery",
                QueryNormalizer.withScholarshipWord(query)
        );

        try {

            // 記錄搜尋開始時間
            long startTime = System.nanoTime();

            // 呼叫 SearchEngine 執行搜尋與排名
            List<Scholarship> results =
                    searchEngine.search(query);

            // 記錄搜尋結束時間
            long endTime = System.nanoTime();

            // 計算搜尋耗時
            double elapsedSeconds =
                    (endTime - startTime) / 1_000_000_000.0;

            double elapsedMillis =
                    (endTime - startTime) / 1_000_000.0;

            // 將搜尋結果傳給前端
            model.addAttribute("results", results);

            // 搜尋結果筆數
            model.addAttribute(
                    "resultCount",
                    results.size()
            );

            // 搜尋耗時（秒）
            model.addAttribute(
                    "searchTime",
                    String.format(
                            Locale.ROOT,
                            "%.3f",
                            elapsedSeconds
                    )
            );

            // 搜尋耗時（毫秒）
            model.addAttribute(
                    "searchTimeMs",
                    String.format(
                            Locale.ROOT,
                            "%.2f",
                            elapsedMillis
                    )
            );

            // 只有成功完成搜尋才記錄搜尋歷史
            model.addAttribute(
                    "searchSuccessful",
                    true
            );

            // 沒有搜尋結果
            if (results.isEmpty()) {

                model.addAttribute(
                        "message",
                        "目前找不到符合條件的獎學金資料。"
                );

            } else if (results.stream()
                    .noneMatch(Scholarship::isQueryMatched)) {

                // 沒有完全符合的結果時顯示提示
                model.addAttribute(
                        "relaxedNotice",
                        "沒有找到完全符合「" + query +
                        "」的網頁，以下是相關的獎學金資訊。"
                );
            }

        } catch (RestClientResponseException e) {

            model.addAttribute(
                    "error",
                    "Tavily 搜尋服務回應失敗（HTTP " +
                    e.getStatusCode().value() +
                    "）。請檢查 API Key、方案額度或 Tavily 帳戶狀態。"
            );

        } catch (RestClientException e) {

            model.addAttribute(
                    "error",
                    "搜尋服務暫時無法連線，請稍後再試。"
            );
        }

        return "index";
    }
}
