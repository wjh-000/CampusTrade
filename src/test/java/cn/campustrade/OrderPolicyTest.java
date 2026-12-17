package cn.campustrade;

import cn.campustrade.common.Problem;
import cn.campustrade.model.TradeOrder;
import cn.campustrade.order.OrderPolicy;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.stream.Stream;

import static cn.campustrade.order.OrderPolicy.Action.*;
import static org.junit.jupiter.api.Assertions.*;

class OrderPolicyTest {
    private final TradeOrder order = new TradeOrder();

    @BeforeEach
    void setup() {
        order.buyerId = 1L;
        order.sellerId = 2L;
        order.status = "PENDING";
        order.expiresAt = 100L;
    }

    // 以截止时间为基准计算 now，无需等待真实时钟或定时任务。
    @Test void sellerCanAcceptOneMillisecondBeforeDeadline() {
        long now = order.expiresAt - 1;
        assertEquals("ACCEPTED", OrderPolicy.next(order, ACCEPT, order.sellerId, false, now));
        // 规则只计算目标状态，数据库条件更新仍需要原状态。
        assertEquals("PENDING", order.status);
    }

    @ParameterizedTest(name = "卖家在截止时刻加 {0} 毫秒接单应冲突")
    @ValueSource(longs = {0, 1})
    void sellerCannotAcceptAtOrAfterDeadline(long offsetMs) {
        long now = order.expiresAt + offsetMs;
        Problem error = assertThrows(Problem.class,
                () -> OrderPolicy.next(order, ACCEPT, order.sellerId, false, now));
        assertEquals(409, error.status);
        assertEquals("CONFLICT", error.code);
        assertEquals("PENDING", order.status);
    }

    // 1 是买家，3 是无关用户。即便传入管理标志，也不能代替卖家接单。
    @ParameterizedTest(name = "非卖家接单 actor={0}, admin={1}, 相对截止时间={2} 毫秒")
    @CsvSource(textBlock = """
            1, false, -1
            1, false,  0
            1, false,  1
            3, false, -1
            3, false,  0
            3, false,  1
            3, true,  -1
            3, true,   0
            3, true,   1
            """)
    void nonSellerIsForbiddenRegardlessOfDeadline(long actor, boolean admin, long offsetMs) {
        long now = order.expiresAt + offsetMs;
        Problem error = assertThrows(Problem.class, () -> OrderPolicy.next(order, ACCEPT, actor, admin, now));
        assertEquals(403, error.status);
        assertEquals("FORBIDDEN", error.code);
        assertEquals("PENDING", order.status);
    }

    @Test void buyerCanConfirmAfterAcceptanceDeadline() {
        order.status = "ACCEPTED";
        // 截止时间只限制卖家接单。已经接单后，买家仍可在面交后确认收货。
        String target = OrderPolicy.next(order, COMPLETE, order.buyerId, false, order.expiresAt + 1);
        assertEquals("COMPLETED", target);
        assertEquals("ACCEPTED", order.status);
    }

    @ParameterizedTest(name = "买家对 {0} 确认收货应返回状态冲突")
    @ValueSource(strings = {"PENDING", "COMPLETED", "CANCELLED", "EXPIRED"})
    void buyerCannotConfirmOutsideAcceptedState(String state) {
        order.status = state;
        Problem error = assertThrows(Problem.class,
                () -> OrderPolicy.next(order, COMPLETE, order.buyerId, false, order.expiresAt + 1));
        assertEquals(409, error.status);
        assertEquals("CONFLICT", error.code);
        assertEquals(state, order.status);
    }

    private static Stream<Arguments> nonBuyerConfirmations() {
        // 2 是卖家，3 是第三人。管理标志只允许代为取消，不能代买家确认收货。
        return Stream.of("PENDING", "ACCEPTED", "COMPLETED", "CANCELLED", "EXPIRED")
                .flatMap(state -> Stream.of(
                        Arguments.of(state, 2L, false),
                        Arguments.of(state, 3L, false),
                        Arguments.of(state, 3L, true)));
    }

    @ParameterizedTest(name = "非买家确认收货优先拒绝权限，状态={0}, actor={1}, admin={2}")
    @MethodSource("nonBuyerConfirmations")
    void nonBuyerCannotConfirmRegardlessOfState(String state, long actor, boolean admin) {
        order.status = state;
        Problem error = assertThrows(Problem.class,
                () -> OrderPolicy.next(order, COMPLETE, actor, admin, order.expiresAt + 1));
        assertEquals(403, error.status);
        assertEquals("FORBIDDEN", error.code);
        assertEquals(state, order.status);
    }

    // 1 是买家，2 是卖家。同一位第三人 3 在管理入口有取消权限，在普通入口没有。
    @ParameterizedTest(name = "允许取消 {0}, actor={1}, admin={2}")
    @CsvSource(textBlock = """
            PENDING,  1, false
            PENDING,  2, false
            PENDING,  3, true
            ACCEPTED, 1, false
            ACCEPTED, 2, false
            ACCEPTED, 3, true
            """)
    void participantsOrAdminMayCancelOpenOrders(String state, long actor, boolean admin) {
        order.status = state;
        assertEquals("CANCELLED", OrderPolicy.next(order, CANCEL, actor, admin, 50));
        // 规则只计算目标状态，服务层还要用原状态做条件更新。
        assertEquals(state, order.status);
    }

    @ParameterizedTest(name = "无关用户取消 {0} 时优先拒绝权限")
    @ValueSource(strings = {"PENDING", "ACCEPTED", "COMPLETED", "CANCELLED", "EXPIRED"})
    void outsiderIsForbiddenRegardlessOfOrderState(String state) {
        order.status = state;
        Problem error = assertThrows(Problem.class, () -> OrderPolicy.next(order, CANCEL, 3, false, 50));
        assertEquals(403, error.status);
        assertEquals("FORBIDDEN", error.code);
        assertEquals(state, order.status);
    }

    @ParameterizedTest(name = "终态拒绝取消 {0}, actor={1}, admin={2}")
    @CsvSource(textBlock = """
            COMPLETED, 1, false
            COMPLETED, 2, false
            COMPLETED, 3, true
            CANCELLED, 1, false
            CANCELLED, 2, false
            CANCELLED, 3, true
            EXPIRED,   1, false
            EXPIRED,   2, false
            EXPIRED,   3, true
            """)
    void participantsAndAdminCannotCancelFinalOrders(String state, long actor, boolean admin) {
        order.status = state;
        Problem error = assertThrows(Problem.class, () -> OrderPolicy.next(order, CANCEL, actor, admin, 50));
        assertEquals(409, error.status);
        assertEquals("CONFLICT", error.code);
        assertEquals(state, order.status);
    }
}
