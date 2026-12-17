package cn.campustrade.common;

public class Problem extends RuntimeException {
    public final int status;
    public final String code;

    public Problem(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static Problem bad(String reason) { return new Problem(400, "INVALID", reason); }
    public static Problem denied() { return new Problem(403, "FORBIDDEN", "没有操作权限"); }
    public static Problem missing() { return new Problem(404, "NOT_FOUND", "记录不存在或已下架"); }
    public static Problem conflict(String reason) { return new Problem(409, "CONFLICT", reason); }
}
