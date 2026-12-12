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
        Map<String, TavilySearchService.Result> results =
                tavilySearchService.search(keyword);

        // 將搜尋結果轉換成 Scholarship
        for (TavilySearchService.Result result : results.values()) {

            Scholarship scholarship =
                    new Scholarship(result.title(), result.url());

            // 先放 Tavily 的摘要；讀到網頁後會換成網頁內容
            scholarship.setDescription(result.content());

            scholarships.add(scholarship);
        }

        return scholarships;
    }
}
