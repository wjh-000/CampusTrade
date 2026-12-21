"""本地内存演练与 MySQL 演练共用的 HTTP 验收。"""
import secrets
import sys
from urllib.error import HTTPError
from urllib.request import urlopen


def check(port, code=None):
    sys.argv = ["smoke.py", port]
    from smoke import call
    flags = call("/config")
    assert flags == {"demo": False, "pilot": True, "expireMinutes": 30, "inviteRequired": code is not None}
    for path in ("/docs", "/v3/api-docs", "/swagger-ui/index.html"):
        try:
            urlopen("http://127.0.0.1:" + port + path, timeout=10)
            raise AssertionError(path)
        except HTTPError as exc:
            assert exc.code == 404, (path, exc.code)
    assert call("/items")["total"] == 0
    call("/auth/login", body=dict(username="buyer", password="Campus@123"), expect=(401,))
    creds = dict(username="trialSeller", password=secrets.token_hex(16))
    form = dict(**creds, nickname="卖家", campus="试用校区")
    if code is not None:
        call("/auth/register", body=form, expect=(403,))
        call("/auth/register", body=dict(**form, inviteCode="wrong"), expect=(403,))
        form["inviteCode"] = code
    else:
        # 公开入口不能让客户端指定角色，也不能跳过密码长度校验。
        call("/auth/register", body=dict(**form, roleName="ADMIN"), expect=(400,))
        call("/auth/register", body={**form, "password": "short"}, expect=(400,))
    assert call("/auth/register", body=form)["roleName"] == "USER"
    seller = call("/auth/login", body=creds)["token"]
    buyer = dict(username="trialBuyer", password=secrets.token_hex(16))
    buyer_form = dict(**buyer, nickname="买家", campus="试用校区")
    if code is not None:
        buyer_form["inviteCode"] = code
    assert call("/auth/register", body=buyer_form)["roleName"] == "USER"
    token = call("/auth/login", body=buyer)["token"]
    call("/admin/users", token, expect=(403,))
    call("/auth/register", body=form, expect=(409,))
    call("/auth/register", body=form, expect=(429,))
    call("/wallet/top-ups", token, dict(amount=1, requestId=secrets.token_hex(16)), expect=(404,))
    call("/wallet/payments/1", token, {}, expect=(404,))
    print("PASS closed docs, clean DB, registration policy, IP quota and offline-only checkout", flush=True)
    item = call("/items", seller, dict(title="恢复测试用书", description="数据库演练", category="BOOKS",
                quality="GOOD", location="图书馆", price=12, stock=1, cover="3"))
    order = call("/orders", token, dict(itemId=item["id"], expectedPrice=12, quantity=1,
                                        requestId=secrets.token_hex(16)))
    path = "/orders/" + str(order["id"])
    call(path + "/ACCEPT", seller, {})
    call(path + "/COMPLETE", token, {})
    assert call("/orders", token)["total"] == 1
    print("PASS offline order completed")
    return creds, token
