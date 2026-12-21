package cn.campustrade.common;

import com.fasterxml.jackson.databind.JsonMappingException;
import jakarta.validation.ConstraintViolationException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.*;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingPathVariableException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.ErrorResponse;

@RestControllerAdvice
class Errors {
    private static final Logger log = LoggerFactory.getLogger(Errors.class);
    private static final String QUANTITY_HINT = "购买数量请填写 1 到 99 之间的整数";
    private static final String SELLING_HINT = "订单方向（selling）请填写 false（我买到的）或 true（我卖出的）";

    @ExceptionHandler(Exception.class)
    ResponseEntity<Api<Void>> handle(Exception e, HttpServletRequest request) {
        if (e instanceof PaginationProblem p) return invalidPagination(request, p.field);
        if (e instanceof SearchPriceProblem price) {
            // 标记仅随本次请求传递，响应继续由下面的通用业务异常分支生成。
            request.setAttribute(SearchPriceProblem.Reason.class.getName(), price.reason);
        }
        if (e instanceof Problem p) return reply(p.status, p.code, p.getMessage());
        if (e instanceof AccessDeniedException) return reply(403, "FORBIDDEN", "没有操作权限");
        if (e instanceof DuplicateKeyException) return reply(409, "DUPLICATE", "记录已存在，请检查后重试");
        if (e instanceof MaxUploadSizeExceededException) return reply(413, "TOO_LARGE", "图片最大 3 MB");
        if (e instanceof NoResourceFoundException) return reply(404, "NOT_FOUND", "资源不存在");
        if (e instanceof MethodArgumentNotValidException validation) {
            var field = validation.getBindingResult().getFieldError();
            if (field == null) return reply(400, "INVALID", "参数错误");
            // 注册和编辑资料使用相同的字段提示，不向用户展示正则表达式和内部字段名。
            String hint = switch (field.getField()) {
                case "quantity" -> QUANTITY_HINT;
                case "username" -> "账号请填写 3 到 24 位英文字母、数字或下划线";
                case "password" -> "密码请填写 8 到 64 个字符，不能全为空格";
                case "nickname" -> "请填写昵称，最多 32 个字符，不能全为空格";
                case "campus" -> "请填写学校或校区，最多 48 个字符，不能全为空格";
                case "inviteCode" -> "注册邀请码最多 64 个字符";
                default -> field.getField() + " " + field.getDefaultMessage();
            };
            return reply(400, "INVALID", hint);
        }
        // 解码失败时还没有请求对象。只读字段路径，避免把原始输入和异常详情回显给客户端。
        if (e instanceof HttpMessageNotReadableException && e.getCause() instanceof JsonMappingException mapping
                && mapping.getPath().stream().anyMatch(ref -> "quantity".equals(ref.getFieldName()))) {
            return reply(400, "INVALID", QUANTITY_HINT);
        }
        var hint = pathVariableHint(e, request);
        if (hint != null) return reply(400, "INVALID", hint.value());
        // 参数转换失败时还没进入控制器。按参数来源、类型和名称匹配，不回显原始输入。
        if (e instanceof MethodArgumentTypeMismatchException mismatch
                && mismatch.getParameter().hasParameterAnnotation(RequestParam.class)) {
            if (mismatch.getRequiredType() == boolean.class && "selling".equals(mismatch.getName())) {
                TraceFilter.markInvalidSelling(request);
                return reply(400, "INVALID", SELLING_HINT);
            }
            if (mismatch.getRequiredType() == int.class) {
                for (var field : PaginationProblem.Field.values()) {
                    if (field.parameter.equals(mismatch.getName())) return invalidPagination(request, field);
                }
            }
        }
        if (e instanceof HttpMessageNotReadableException || e instanceof ConstraintViolationException
                || e instanceof MethodArgumentTypeMismatchException) {
            return reply(400, "INVALID", "请检查字段名称、格式和参数范围");
        }
        if (e instanceof ErrorResponse error) return reply(error.getStatusCode().value(), "HTTP_ERROR", "请求格式或方法错误");
        log.error("请求处理失败", e);
        return reply(500, "INTERNAL", "暂时无法处理，请凭请求编号排查");
    }

    private static PathVariableHint pathVariableHint(Exception e, HttpServletRequest request) {
        MethodParameter parameter;
        String field;
        if (e instanceof MethodArgumentTypeMismatchException mismatch) {
            parameter = mismatch.getParameter();
            field = mismatch.getName();
        } else if (e instanceof MissingPathVariableException missing && missing.isMissingAfterConversion()) {
            // 全空格的动作名可能被转成 null。路径模板本身缺少变量时仍保留框架的错误状态。
            parameter = missing.getParameter();
            field = missing.getVariableName();
        } else {
            return null;
        }
        if (!parameter.hasParameterAnnotation(PathVariable.class)) return null;
        var hint = parameter.getParameterAnnotation(PathVariableHint.class);
        // 只依据框架识别的参数名做标记，不传递用户输入的操作值。
        if (hint != null && "action".equals(field)) TraceFilter.markInvalidOrderAction(request);
        return hint;
    }

    private ResponseEntity<Api<Void>> invalidPagination(HttpServletRequest request, PaginationProblem.Field field) {
        // 只标记当前请求，统一由 TraceFilter 在请求结束时记录一次。
        request.setAttribute(PaginationProblem.Field.class.getName(), field);
        return reply(400, "INVALID", field.hint);
    }

    private ResponseEntity<Api<Void>> reply(int status, String code, String message) {
        return ResponseEntity.status(status).body(Api.error(code, message));
    }
}
