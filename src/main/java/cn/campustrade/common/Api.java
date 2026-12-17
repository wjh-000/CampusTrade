package cn.campustrade.common;

import java.util.List;
import java.util.function.Supplier;

/** HTTP 状态供通用客户端判断，业务 code 和 message 供页面反馈。 */
public record Api<T>(String code, String message, T data) {
    public static <T> Api<T> ok(T data) {
        return new Api<>("OK", "成功", data);
    }

    public static Api<Void> error(String code, String message) {
        return new Api<>(code, message, null);
    }

    public record Page<T>(List<T> rows, long total, int page, int size) {}

    private static final int MAX_PAGE = 10_000;
    private static final int MAX_SIZE = 50;
    // 由 PaginationProblem.Field 共享提示，让格式错误和数值越界使用同一份范围说明。
    static final String PAGE_HINT = "页码（page）请填写 1 到 " + MAX_PAGE + " 之间的整数";
    static final String SIZE_HINT = "每页条数（size）请填写 1 到 " + MAX_SIZE + " 之间的整数";

    public static <T> Page<T> page(int page, int size, Supplier<Long> count,
                                   java.util.function.Function<String, List<T>> query) {
        if (page < 1 || page > MAX_PAGE) throw new PaginationProblem(PaginationProblem.Field.PAGE);
        if (size < 1 || size > MAX_SIZE) throw new PaginationProblem(PaginationProblem.Field.SIZE);
        int offset = (page - 1) * size;
        long total = count.get();
        // 没有匹配项或已经翻过最后一页。保留真实总数，省去本次列表查询。
        if (offset >= total) {
            return new Page<>(List.of(), total, page, size);
        }
        // 此处只拼接校验后的 int，禁止将用户提供的排序或 SQL 片段传给 last。
        String limit = "LIMIT " + size + " OFFSET " + offset;
        return new Page<>(query.apply(limit), total, page, size);
    }
}
