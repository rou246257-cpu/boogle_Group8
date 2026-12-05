
package boogle;

import java.util.List;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestClientException;

@Controller
public class SearchController {

    private final SearchEngine searchEngine;

    // 改為使用新的搜尋引擎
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

        model.addAttribute("query", query);

        // 檢查是否輸入關鍵字
        if (query == null || query.trim().isEmpty()) {
            model.addAttribute(
                    "error",
                    "請輸入搜尋關鍵字。"
            );
            return "index";
        }

        try {
            // 呼叫 SearchEngine 執行搜尋與排名
            List<Scholarship> results =
                    searchEngine.search(query);

            model.addAttribute("results", results);

            if (results.isEmpty()) {
                model.addAttribute(
                        "message",
                        "目前找不到符合條件的獎學金資料。"
                );
            }

        } catch (RestClientResponseException e) {
            model.addAttribute(
                    "error",
                    "Tavily 搜尋服務回應失敗（HTTP " +
                    e.getStatusCode().value() + "）。請檢查 API Key、方案額度或 Tavily 帳戶狀態。"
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
