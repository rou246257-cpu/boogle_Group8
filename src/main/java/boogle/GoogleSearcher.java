
package boogle;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

@Service
public class GoogleSearcher {

    private final TavilySearchService tavilySearchService;

    // 使用原本 HW8 的 Tavily 搜尋服務
    public GoogleSearcher(TavilySearchService tavilySearchService) {
        this.tavilySearchService = tavilySearchService;
    }

    // 搜尋獎學金並轉換成 Scholarship 物件
    public List<Scholarship> search(String keyword) {

        List<Scholarship> scholarships = new ArrayList<>();

        if (keyword == null || keyword.trim().isEmpty()) {
            return scholarships;
        }

        // 呼叫原本的 Tavily API
        Map<String, String> results =
                tavilySearchService.search(keyword);

        // 將搜尋結果轉換成 Scholarship
        for (Map.Entry<String, String> entry : results.entrySet()) {

            String title = entry.getKey();
            String url = entry.getValue();

            Scholarship scholarship =
                    new Scholarship(title, url);

            scholarships.add(scholarship);
        }

        return scholarships;
    }
}
