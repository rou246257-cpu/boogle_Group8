
package boogle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class WebNode {

    private final Scholarship scholarship;
    private WebNode parent;
    private final List<WebNode> children;

    // 建立網頁節點
    public WebNode(Scholarship scholarship) {

        this.scholarship =
                Objects.requireNonNull(
                        scholarship,
                        "Scholarship 不能為 null"
                );

        this.parent = null;
        this.children = new ArrayList<>();
    }

    // 加入子節點
    public void addChild(WebNode child) {

        if (child == null || child == this) {
            return;
        }

        // 避免形成循環，例如 A → B → A
        if (child.isAncestorOf(this)) {
            return;
        }

        // 避免加入網址相同的子節點
        for (WebNode existing : children) {

            if (existing == child) {
                return;
            }

            if (Objects.equals(
                    existing.getScholarship().getUrl(),
                    child.getScholarship().getUrl()
            )) {
                return;
            }
        }

        // 如果原本已有父節點，先解除舊關係
        if (child.parent != null) {
            child.parent.children.remove(child);
        }

        children.add(child);
        child.parent = this;
    }

    // 判斷目前節點是否為指定節點的祖先
    private boolean isAncestorOf(WebNode node) {

        WebNode current = node;

        while (current != null) {

            if (current == this) {
                return true;
            }

            current = current.parent;
        }

        return false;
    }

    // 取得獎學金資料
    public Scholarship getScholarship() {
        return scholarship;
    }

    // 取得父節點
    public WebNode getParent() {
        return parent;
    }

    // 取得子節點清單
    public List<WebNode> getChildren() {
        return Collections.unmodifiableList(children);
    }

    // 計算節點位於第幾層
    public int getDepth() {

        int depth = 0;
        WebNode current = parent;

        while (current != null) {
            depth++;
            current = current.parent;
        }

        return depth;
    }

    // 計算目前節點與所有子節點的總分
    public double calculateTotalScore() {

        double total = scholarship.getScore();

        for (WebNode child : children) {
            total += child.calculateTotalScore();
        }

        return total;
    }

    // 計算目前節點以下共有多少個子節點
    public int countDescendants() {

        int count = 0;

        for (WebNode child : children) {
            count++;
            count += child.countDescendants();
        }

        return count;
    }
}
