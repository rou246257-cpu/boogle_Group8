package boogle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class SearchEngineTest {

    @Test
    void ignoresScholarshipNavigationOnAnAdmissionsCategoryPage() {
        Scholarship admissionsPage = new Scholarship(
                "國立政治大學人工智慧應用學士學位學程-招生訊息",
                "https://bpai.nccu.edu.tw/PageDoc?fid=12552"
        );

        assertFalse(
                SearchEngine.isScholarshipRelated(
                        admissionsPage,
                        "學生資訊 獎學金公告 最新消息 招生資訊"
                )
        );

        Scholarship scholarshipAnnouncement =
                new Scholarship(
                        "國立政治大學德利盟AI獎學金申請公告",
                        "https://www.nccu.edu.tw/scholarship"
                );

        assertTrue(
                SearchEngine.isScholarshipRelated(
                        scholarshipAnnouncement,
                        "申請對象及申請程序"
                )
        );
    }

    @Test
    void refreshesDeadlinesFromCachedPageText() {
        SearchEngine searchEngine =
                new SearchEngine(
                        new GoogleSearcher(
                                new TavilySearchService()
                        )
                );

        try {
            Scholarship cachedResult =
                    new Scholarship(
                            "傑出人才獎學金－申請須知",
                            "https://www.esunfhc.com/zh-tw/" +
                            "Foundation/volunteer/Scholarship/Scholarship-Plan"
                    );

            cachedResult.setDeadline("未提供");
            cachedResult.setContentText(
                    "本獎學金申請時間為每年8月1日起至9月20日止"
            );

            searchEngine.refreshCachedDeadlines(
                    List.of(cachedResult)
            );

            assertEquals(
                    "9月20日（年份未確認）",
                    cachedResult.getDeadline()
            );
        } finally {
            searchEngine.shutdown();
        }
    }
}
