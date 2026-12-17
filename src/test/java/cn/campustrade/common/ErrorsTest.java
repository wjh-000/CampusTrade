package cn.campustrade.common;

import cn.campustrade.model.Account;
import cn.campustrade.order.OrderPolicy;
import cn.campustrade.order.TradeController;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.MethodParameter;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.bind.MissingPathVariableException;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class ErrorsTest {
    // 同一个异常有两种来源。模板缺少变量时必须保留 500，不能引导用户修改操作名。
    @ParameterizedTest(name = "{0}，转换后才缺失={1}，期望 {2} / {3}")
    @CsvSource(textBlock = """
            id,     false, 500, HTTP_ERROR, 请求格式或方法错误
            action, false, 500, HTTP_ERROR, 请求格式或方法错误
            id,     true,  400, HTTP_ERROR, 请求格式或方法错误
            action, true,  400, INVALID,    订单操作（action）请使用大写 ACCEPT（接单）、COMPLETE（确认收货）或 CANCEL（取消订单）
            """)
    void distinguishesMissingPathVariableFromConversion(String field, boolean afterConversion,
                                                        int status, String code, String message)
            throws NoSuchMethodException {
        // 使用实际控制器的参数与注解，避免在测试里复刻一套提示规则。
        var change = TradeController.class.getMethod("change", Account.class, long.class, OrderPolicy.Action.class);
        var parameter = Arrays.stream(change.getParameters())
                .filter(p -> p.getName().equals(field) && p.isAnnotationPresent(PathVariable.class))
                .findFirst()
                .orElseThrow(() -> new AssertionError("订单接口缺少路径参数 " + field));
        var error = new MissingPathVariableException(field, MethodParameter.forParameter(parameter), afterConversion);

        var response = new Errors().handle(error, new MockHttpServletRequest());

        assertAll(
                () -> assertEquals(status, response.getStatusCode().value()),
                () -> assertEquals(new Api<Void>(code, message, null), response.getBody()));
    }
}
