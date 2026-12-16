package boogle;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class HTMLHandlerTest {

    private final HTMLHandler handler = new HTMLHandler();

    private final ScholarshipExtractor extractor =
            new ScholarshipExtractor();

    // 政大金融系公告的版面：發布日期在正文區塊外、標題正下方
    private static final String TITLE =
            "[獎學金]財團法人上海商業儲蓄銀行文教基金會獎學金" +
            "(9/22前提出申請) | 國立政治大學金融學系";

    private static final String HTML =
            "<html><head><title>" + TITLE + "</title></head><body>" +
            "<nav>首頁 最新消息</nav>" +
            "<div class='mtitle'><h2>[獎學金]財團法人上海商業儲蓄銀行" +
            "文教基金會獎學金(9/22前提出申請)</h2></div>" +
            "<div class='minfo'>- 2025-09-03 - 蔡明潔 - 大學 獎助學金</div>" +
            "<section id='content'><p>1.名額：3名，低收入戶優先。</p>" +
            "<p>2.請符合資格且有意願申請的同學，於9/22(一)下午5點前" +
            "備妥下列文件並交至系辦：申請表、成績單、操行成績、" +
            "匯款同意書。</p><p>附件：114年上海商銀文教基金會獎學金" +
            "</p></section>" +
            "<aside>最新消息 2026-12-10 其他公告</aside>" +
            "</body></html>";

    @Test
    void findsPublishDateOutsideMainContent() {
        assertEquals(
                "2025-09-03",
                handler.extractPublishDates(HTML, TITLE)
        );
    }

    @Test
    void readsStandardPublishDateMetadata() {
        String html =
                "<html><head><meta property='article:published_time' " +
                "content='2025-11-20T09:00:00+08:00'></head>" +
                "<body><p>內容</p></body></html>";

        assertEquals(
                "2025-11-20",
                handler.extractPublishDates(html, "公告")
        );
    }

    @Test
    void publishDateLetsYearlessDeadlineBeResolved() {
        String text = handler.extractMainText(HTML) +
                "\n發布日期：" +
                handler.extractPublishDates(HTML, TITLE);

        assertEquals(
                "2025年9月22日（推測年份，已截止）",
                extractor.extractDeadline(
                        TITLE,
                        text,
                        "https://banking.nccu.edu.tw/zh_tw/News/94727233"
                )
        );
    }
}
