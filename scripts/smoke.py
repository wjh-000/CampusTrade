"""仅用于本地测试库。真实 HTTP 请求会创建账号、商品、订单和通知。"""
import json
import sys
import uuid
from concurrent.futures import ThreadPoolExecutor
from threading import Barrier
from urllib.error import HTTPError
from urllib.request import Request, urlopen

base = "http://127.0.0.1:" + str(int(sys.argv[1]) if len(sys.argv) > 1 else 18081) + "/api"
prefix = uuid.uuid4().hex[:8]


def call(path, token="", body=None, method=None, expect=(200,)):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    data = None if body is None else json.dumps(body).encode()
    req = Request(base + path, data, headers, method=method)
    try:
        response = urlopen(req, timeout=20)
    except HTTPError as exc:
        response = exc
    with response:
        payload = json.load(response)
        assert response.status in expect, (path, response.status, payload.get("message"))
        return payload["data"]


def signup(n):
    creds = dict(username=prefix + str(n), password=uuid.uuid4().hex)
    call("/auth/register", body=dict(**creds, nickname="同学" + str(n), campus="测试校区"))
    return call("/auth/login", body=creds)["token"]


def race(actors, fn):
    gate = Barrier(len(actors))

    def run(actor):
        gate.wait(timeout=10)
        return fn(actor)
    with ThreadPoolExecutor(max_workers=len(actors)) as pool:
        return list(pool.map(run, actors))


if __name__ == "__main__":
    seller = signup(0)
    buyers = [signup(i) for i in range(1, 9)]
    form = dict(title="TEST-" + prefix, description="联调用例", category="BOOKS",
                quality="GOOD", location="图书馆", price=29.9, stock=1, cover="3")
    item = call("/items", seller, form)
    path = "/items/" + str(item["id"])
    assert call(path)["price"] == call(path)["price"] == 29.9
    call("/items/hot")
    call(path, buyers[0], dict(**form, version=0), "PUT", (403,))
    form.update(price=19.9, version=0)
    call(path, seller, form, "PUT")
    assert call(path)["price"] == 19.9
    assert call("/items?q=" + prefix + "&category=BOOKS&min=10&max=20")["total"] == 1
    call("/admin/users", buyers[0], expect=(403,))
    print("PASS register, login, access control, search, edit and cache invalidation")

    request = dict(itemId=item["id"], expectedPrice=19.9, quantity=1, requestId=uuid.uuid4().hex)
    results = race(buyers, lambda token: call("/orders", token, request, expect=(200, 409)))
    assert sum(r is not None for r in results) == 1 and call(path)["stock"] == 0
    winner = next(i for i, r in enumerate(results) if r)
    order = results[winner]
    oid = "/orders/" + str(order["id"])
    assert call("/orders", buyers[winner], request)["id"] == order["id"]
    call(oid + "/CANCEL", buyers[(winner + 1) % 8], {}, expect=(403,))
    cancelled = race([seller, buyers[winner]], lambda t: call(oid + "/CANCEL", t, {}, expect=(200, 409)))
    assert sum(r is not None for r in cancelled) == 1 and call(path)["stock"] == 1
    print("PASS 8 buyers, 1 reserved, 7 conflicts, 2 cancellations, 1 restock")

    request.update(requestId=uuid.uuid4().hex)
    retries = race([buyers[0]] * 8, lambda token: call("/orders", token, request))
    assert len({r["id"] for r in retries}) == 1 and call(path)["stock"] == 0
    oid = "/orders/" + str(retries[0]["id"])
    call(oid + "/ACCEPT", seller, {})
    call(oid + "/COMPLETE", buyers[0], {})
    assert call(path)["sales"] == 1
    assert call("/notices/unread", seller) == 5
    call("/notices/read", seller, method="PATCH")
    assert call("/notices/unread", seller) == 0
    call(path + "?active=false", seller, method="PATCH")
    call(path, expect=(404,))
    print("PASS 8 identical requests, 1 order, handoff, notices, delisting")
