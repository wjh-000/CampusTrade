package cn.campustrade.common;

/** 搜索价格校验失败。页面使用中文提示，访问日志只使用固定枚举名。 */
public final class SearchPriceProblem extends Problem {
    public enum Reason {
        NEGATIVE_MIN("最低价不能小于 0"),
        NEGATIVE_MAX("最高价不能小于 0"),
        REVERSED_RANGE("最低价不能高于最高价，请调整其中一项");

        private final String hint;

        Reason(String hint) {
            this.hint = hint;
        }
    }

    final Reason reason;

    public SearchPriceProblem(Reason reason) {
        super(400, "INVALID", reason.hint);
        this.reason = reason;
    }
}
