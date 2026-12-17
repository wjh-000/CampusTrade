package cn.campustrade.common;

/** 用固定字段标识传递分页错误，不依赖中文提示，也不携带用户提交的值。 */
final class PaginationProblem extends Problem {
    enum Field {
        PAGE("page", Api.PAGE_HINT),
        SIZE("size", Api.SIZE_HINT);

        final String parameter;
        final String hint;

        Field(String parameter, String hint) {
            this.parameter = parameter;
            this.hint = hint;
        }
    }

    final Field field;

    PaginationProblem(Field field) {
        super(400, "INVALID", field.hint);
        this.field = field;
    }
}
