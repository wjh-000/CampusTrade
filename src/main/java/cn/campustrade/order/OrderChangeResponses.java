package cn.campustrade.order;

import cn.campustrade.common.Api;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import java.lang.annotation.*;

/** 共享登录和订单不存在的说明。普通入口还要校验操作名，所以 400 由两个入口分别声明。 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@ApiResponses({
    @ApiResponse(responseCode = "401", description = "未登录或登录凭证失效，请重新登录",
        content = @Content(mediaType = "application/json", schema = @Schema(implementation = Api.class),
            examples = @ExampleObject(value = """
                {"code":"UNAUTHENTICATED","message":"请重新登录","data":null}
                """))),
    @ApiResponse(responseCode = "404", description = "未找到订单，请核对订单编号",
        content = @Content(mediaType = "application/json", schema = @Schema(implementation = Api.class),
            examples = @ExampleObject(value = """
                {"code":"NOT_FOUND","message":"记录不存在或已下架","data":null}
                """)))
})
public @interface OrderChangeResponses {
    String INVALID_ID = """
            {"code":"INVALID","message":"请检查字段名称、格式和参数范围","data":null}
            """;

    String CANCEL_CONFLICT = """
            {"code":"CONFLICT","message":"订单已结束","data":null}
            """;
}
