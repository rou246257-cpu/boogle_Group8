package boogle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import org.junit.jupiter.api.Test;

class ScholarshipExtractorTest {

    private final ScholarshipExtractor extractor =
            new ScholarshipExtractor();

    @Test
    void extractsAndExpiresTitleDeadlineUsingAcademicYear() {
        String title =
                "CFA考試獎學金申請至9月24日";
        String text =
                "115學年提供獎學金名額，財管系學生可申請。";

        String expectedDate = LocalDate.of(2026, 9, 24)
                .format(DateTimeFormatter.ofPattern(
                        "yyyy年M月d日",
                        Locale.ROOT
                ));
        String expected = LocalDate.of(2026, 9, 24)
                .isBefore(LocalDate.now())
                ? expectedDate + "（已截止）"
                : expectedDate;

        assertEquals(
                expected,
                extractor.extractDeadline(title, text)
        );
    }

    @Test
    void extractsDeadlineFromLabeledBodyText() {
        assertEquals(
                "2027年1月15日",
                extractor.extractDeadline(
                        "申請截止日期：2027年1月15日"
                )
        );
    }

    @Test
    void extractsDeadlineFromApplicationCutoffDayLabel() {
        String date = "2026年9月16日";
        String expected = LocalDate.of(2026, 9, 16)
                .isBefore(LocalDate.now())
                ? date + "（已截止）"
                : date;

        assertEquals(
                expected,
                extractor.extractDeadline(
                        "申請截止日：115年9月16日(星期三)中午12點"
                )
        );
    }

    @Test
    void extractsEndOfAnnualApplicationPeriod() {
        assertEquals(
                "9月20日（年份未確認）",
                extractor.extractDeadline(
                        "傑出人才獎學金－申請須知",
                        "本獎學金申請時間為每年8月1日起至9月20日止",
                        "https://www.esunfhc.com/zh-tw/" +
                        "Foundation/volunteer/Scholarship/Scholarship-Plan"
                )
        );
    }

    @Test
    void extractsDeadlineBeforeSubmissionInstruction() {
        String date = "2026年4月8日";
        String expected = LocalDate.of(2026, 4, 8)
                .isBefore(LocalDate.now())
                ? date + "（已截止）"
                : date;

        assertEquals(
                expected,
                extractor.extractDeadline(
                        "申請程序：申請人應備齊文件，" +
                        "於115年04月08日(三) 17:00前寄至本中心信箱"
                )
        );
        assertEquals(
                "未提供",
                extractor.extractDeadline(
                        "活動將於115年04月08日(三) 17:00舉行"
                )
        );
    }

    @Test
    void extractsEndOfApplicationRangeAndInfersRocYear() {
        String date = "2020年10月15日";
        String expected = LocalDate.of(2020, 10, 15)
                .isBefore(LocalDate.now())
                ? date + "（已截止）"
                : date;

        assertEquals(
                expected,
                extractor.extractDeadline(
                        "申請日期自109年9月15日起至10月15日止"
                )
        );
    }

    @Test
    void extractsEndOfApplicationDateRangeWithTwoDigitRocYear() {
        String date = "2009年3月9日";
        String expected = LocalDate.of(2009, 3, 9)
                .isBefore(LocalDate.now())
                ? date + "（已截止）"
                : date;

        assertEquals(
                expected,
                extractor.extractDeadline(
                        "（一）申請日期：98年 2月23日~98年3月9日"
                )
        );
        assertEquals(
                "未提供",
                extractor.extractDeadline("申請日期：98年3月9日")
        );
    }

    @Test
    void extractsEligibilityFromAwardRecipientSection() {
        String eligibility =
                "完成註冊並實際就讀本所之研一學生," +
                "並有興趣了解與學習國際設計事務者。";

        assertEquals(
                eligibility,
                extractor.extractEligibility(
                        "二. 獎助對象：完成註冊並實際就讀本所之研一學生，" +
                        "並有興趣了解與學習國際設計事務者。" +
                        " 三. 獎助名額：至多四名。"
                )
        );
    }

    @Test
    void extractsTildeRangeEndUsingPublishedYear() {
        String text =
                "Published At：2026-02-11 " +
                "申請繳件：2/23(一)~3/6(五)17:00止";
        String date = "2026年3月6日";
        String expected = LocalDate.of(2026, 3, 6)
                .isBefore(LocalDate.now())
                ? date + "（已截止）"
                : date;

        assertEquals(
                expected,
                extractor.extractDeadline(
                        "國際企業學系系級獎學金申請",
                        text,
                        "https://management.ntu.edu.tw/en/IB/board/detail/sn/20540"
                )
        );
    }

    @Test
    void doesNotUseAnnouncementDeadlinesForTaggedNewsListing() {
        String title = "獎助學金 - 國立政治大學金融學系";
        String text =
                "獎助學金公告：陳果夫先生獎學金10月26日截止。";
        String url =
                "https://banking.nccu.edu.tw/zh_tw/News" +
                "?tags%5B%5D=5ba4b4241d41c872240051b3";

        assertEquals(
                "未提供",
                extractor.extractDeadline(title, text, url)
        );
    }

    @Test
    void recognizesGenericDepartmentScholarshipOverview() {
        String title = "國立臺北大學金融與合作經營學系";
        String text =
                "獎助學金(含辦法與表單) 獎學金公告 " +
                "臺北大學校內外獎學金 申請截止日期：2024年9月26日";
        String url =
                "https://coop.ntpu.edu.tw/page.php?id=141&ids=1";

        assertTrue(
                extractor.isScholarshipListingPage(title, text, url)
        );
        assertEquals(
                "未提供",
                extractor.extractDeadline(title, text, url)
        );
    }

    @Test
    void recognizesMultiScholarshipGuideAsOverview() {
        String title =
                "中山 / 聯發科 / 台達電子等台灣企業獎學金" +
                "（2026 完整指南）";
        String text =
                "聯發科、台達電等企業提供獎學金，" +
                "金額多為每年新台幣100至300萬元。";
        String url =
                "https://drg.best/knowledge/taiwan-corporate-scholarship-2026";

        assertTrue(
                extractor.isScholarshipListingPage(title, text, url)
        );
        assertEquals(
                "未提供",
                extractor.extractDeadline(title, text, url)
        );
    }

    @Test
    void recognizesUniversityScholarshipIndexTitleAsOverview() {
        String title = "獎學金 - 臺北醫學大學";
        String text =
                "項目、對象、申請資格與頒發獎勵。" +
                "博士生入學優異獎學金，每人每學期新臺幣5萬元。";
        String url =
                "https://gimbc.tmu.edu.tw/獎學金?lang=zh-hant";

        assertTrue(
                extractor.isScholarshipListingPage(title, text, url)
        );
        assertEquals(
                "未提供",
                extractor.extractDeadline(title, text, url)
        );
    }

    @Test
    void doesNotAssignAmountFromJapaneseScholarshipSystemOverview() {
        String title =
                "獎學金制度 - 日本留學代辦 | 語言學校 | 大學";
        String text =
                "日本獎學金制度每月提供242,000円，" +
                "不同計畫有各自的資格與申請方式。";
        String url =
                "https://www.japan.edu.hk/information/scholarship";

        assertTrue(
                extractor.isScholarshipListingPage(title, text, url)
        );
        assertEquals(
                "未提供",
                extractor.extractAmount(title, text, url)
        );
    }

    @Test
    void doesNotAssignAmountFromGeneralScholarshipArticle() {
        String title =
                "日本學校冷知識：大部分獎學金原來要還";
        String text =
                "部分日本獎學金每月可達242,000円，" +
                "但不同制度的內容各有不同。";
        String url = "https://example.com/article";

        assertTrue(
                extractor.isScholarshipListingPage(title, text, url)
        );
        assertEquals(
                "未提供",
                extractor.extractAmount(title, text, url)
        );
    }

    @Test
    void stillExtractsAmountForAnIndividualScholarshipAnnouncement() {
        assertEquals(
                "242,000円",
                extractor.extractAmount(
                        "日本研究獎學金申請公告",
                        "本獎學金每月提供242,000円，供博士生申請。",
                        "https://example.edu.tw/scholarship/announcement"
                )
        );
    }

    @Test
    void extractsCategoryAmountsFromScholarshipAmountSection() {
        String text =
                "三、獎學金金額及名額\n" +
                "1. 獎學金金額\n" +
                "1)管理類：一學年新臺幣20萬元整，" +
                "分2次於每學期發放。\n" +
                "2)科技類：一學年新臺幣20萬元整，" +
                "分2次於每學期發放。\n" +
                "3)人文類：一學年新臺幣10萬元整，" +
                "分2次於每學期發放。\n" +
                "2. 獎學金名額由遴選委員會決議分配之。";

        assertEquals(
                "管理類：新臺幣20萬元（每年）；" +
                "科技類：新臺幣20萬元（每年）；" +
                "人文類：新臺幣10萬元（每年）",
                extractor.extractAmount(
                        "傑出人才獎學金－申請須知",
                        text,
                        "https://www.esunfhc.com/zh-tw/" +
                        "Foundation/volunteer/Scholarship/Scholarship-Plan"
                )
        );
    }

    @Test
    void stillExtractsDeadlineForIndividualNewsPost() {
        assertEquals(
                "2026年10月8日（已截止）",
                extractor.extractDeadline(
                        "校友獎助學金公告(10/8申請截止)",
                        "公告內容",
                        "https://banking.nccu.edu.tw/zh_tw/News/announcement-123"
                )
        );
    }

    @Test
    void prefersTitleDeadlineOverPagePublicationDate() {
        String title =
                "國立政治大學金融系校友獎助學金公告(10/8申請截止)";
        String text =
                "2026-09-23 請有意願申請的同學於10/8前提出申請。";

        String expectedDate = LocalDate.of(
                LocalDate.now().getYear(), 10, 8
        ).format(DateTimeFormatter.ofPattern(
                "yyyy年M月d日",
                Locale.ROOT
        ));
        String expected = LocalDate.of(
                LocalDate.now().getYear(), 10, 8
        ).isBefore(LocalDate.now())
                ? expectedDate + "（已截止）"
                : expectedDate;

        assertEquals(
                expected,
                extractor.extractDeadline(title, text)
        );
    }

    @Test
    void doesNotTreatBeneficiaryCountAsScholarshipAmount() {
        assertEquals(
                "未提供",
                extractor.extractAmount(
                        "金融總會獎助學金累計逾1.7萬名學生受惠。"
                )
        );
    }

    @Test
    void skipsBeneficiaryCountAndFindsActualScholarshipAmount() {
        assertEquals(
                "新臺幣6920萬元",
                extractor.extractAmount(
                        "獎助學金累計逾1.7萬名學生受惠，" +
                        "本次發放總金額達新臺幣6920萬元。"
                )
        );
    }

    @Test
    void extractsAwardTotalInsteadOfBeneficiaryCountFromNewsArticle() {
        String article =
                "累計受惠學生超過1萬7500名，感謝多年來持續捐款，" +
                "透過獎助學金支持經濟弱勢、家庭變故的同學，" +
                "此次合計有來自全台116所大專院校、1384名同學獲獎，" +
                "發放獎助總金額達新臺幣6920萬元。";

        assertEquals(
                "新臺幣6920萬元",
                extractor.extractAmount(article)
        );
    }

    @Test
    void findsLatestFullDateAcrossFormats() {
        assertEquals(
                LocalDate.of(2026, 3, 3),
                ScholarshipExtractor.findLatestPageDate(
                        "公告：2025/3/1。民國114年5月6日更新。" +
                        "Deadline: March 3, 2026. 令和7年1月2日。" +
                        "Posted 5 June 2025."
                )
        );
    }

    @Test
    void latestPageDateIgnoresYearlessInvalidAndFarFutureDates() {
        assertNull(
                ScholarshipExtractor.findLatestPageDate(
                        "每年3月31日截止，2026/13/45，" +
                        (LocalDate.now().getYear() + 10) + "/1/1 願景"
                )
        );
    }

    @Test
    void infersDeadlineYearFromPublishDate() {
        // 政大金融系「上海商銀文教基金會獎學金」公告的寫法
        String title =
                "[獎學金]財團法人上海商業儲蓄銀行文教基金會獎學金" +
                "(9/22前提出申請)";
        String text =
                "2025-09-03 請備齊申請表、成績單，" +
                "於9/22(一)下午5點前送至系辦。" +
                "附件：114年上海商銀獎學金申請表.pdf";

        assertEquals(
                "2025年9月22日（推測年份，已截止）",
                extractor.extractDeadline(
                        title,
                        text,
                        "https://banking.nccu.edu.tw/zh_tw/News/94727233"
                )
        );
    }

    @Test
    void inferredYearCanRollOverToNextYear() {
        LocalDate expected = LocalDate.of(2026, 1, 15);
        String suffix = expected.isBefore(LocalDate.now())
                ? "（推測年份，已截止）"
                : "（推測年份）";

        assertEquals(
                "2026年1月15日" + suffix,
                extractor.extractDeadline(
                        "獎學金公告(1/15前提出申請)",
                        "發布日期：2025-12-01"
                )
        );
    }

    @Test
    void yearlessDeadlineStaysUnconfirmedWithoutAnyPageDate() {
        assertEquals(
                "9月22日（年份未確認）",
                extractor.extractDeadline(
                        "獎學金公告(9/22前提出申請)",
                        "請於期限內提出申請。"
                )
        );
    }

    @Test
    void acceptsChineseTimeOfDayBeforeDeadline() {
        String date = "2026年4月8日";
        String expected = LocalDate.of(2026, 4, 8)
                .isBefore(LocalDate.now())
                ? date + "（已截止）"
                : date;

        assertEquals(
                expected,
                extractor.extractDeadline(
                        "請於115年4月8日(三)中午12點前寄至本中心信箱"
                )
        );
    }

    @Test
    void rangeEndWithoutYearInheritsStartYear() {
        String date = "2026年3月31日";
        String expected = LocalDate.of(2026, 3, 31)
                .isBefore(LocalDate.now())
                ? date + "（已截止）"
                : date;

        assertEquals(
                expected,
                extractor.extractDeadline(
                        "申請期間：2026/3/1 ~ 3/31"
                )
        );
    }

    @Test
    void dateBeforeWithoutActionIsNotTreatedAsDeadline() {
        assertEquals(
                "未提供",
                extractor.extractDeadline(
                        "本系於十年前成立，3/5前後將舉辦說明會。"
                )
        );
    }
}
