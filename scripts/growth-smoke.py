"""需要独立测试库和 ADMIN_PASSWORD。通过 HTTP 核对第三阶段的真实 MySQL 行为。"""
import os
import time
import uuid
from smoke import call, race, signup, prefix


admin = call("/auth/login", body=dict(username="admin", password=os.environ["ADMIN_PASSWORD"]))["token"]
seller = signup(0)
buyers = [signup(i) for i in range(1, 9)]
item = call("/items", seller, dict(title="OFFER-" + prefix, description="优惠测试", category="LIFE",
            quality="GOOD", location="北门", price=29.90, stock=3, cover="3"))
iid = item["id"]
for _ in range(2):
    call("/me/history/" + str(iid), buyers[0], method="PUT")
assert len(call("/me/history", buyers[0])) == 1 and not call("/me/history", buyers[1])
assert call("/me/recommendations", buyers[0])[0]["category"] == "LIFE"
assert call("/me/history", buyers[0], method="DELETE") == 1
call("/admin/insights", seller, expect=(403,))
before = call("/admin/insights", admin)["days"]
assert len(before) == 7


def create(kind):
    return call("/promotions", seller, dict(itemId=iid, kind=kind, quota=1, minSpend=0,
                discount=5, startsAt=0, endsAt=int(time.time()*1000) + 600000))["id"]


def order(token, offer, code):
    return call("/orders", token, dict(itemId=iid, quantity=1, expectedPrice=29.9,
                promotionId=offer, requestId=code), expect=(200, 409))


coupon = create("COUPON")
claim = "/promotions/" + str(coupon) + "/claim"
winners = race(buyers, lambda b: call(claim, b, method="PUT", expect=(200, 409)))
assert winners.count(True) == 1
buyer = buyers[winners.index(True)]
call(claim, buyer, method="PUT")
assert call("/promotions?mine=true", buyer)["rows"][0]["held"]
code = uuid.uuid4().hex
discounted = order(buyer, coupon, code)
assert discounted["total"] == 24.9
assert order(buyer, coupon, code)["id"] == discounted["id"]
assert order(buyer, coupon, uuid.uuid4().hex) is None
oid = "/orders/" + str(discounted["id"])
call(oid + "/ACCEPT", seller, method="POST")
call(oid + "/COMPLETE", buyer, method="POST")
after = call("/admin/insights", admin)["days"]
assert round(sum(d["amount"] for d in after)-sum(d["amount"] for d in before), 2) == 24.9
print("PASS private history, picks, single coupon, retry and discounted sales dashboard")
flash = create("FLASH")
orders = race(buyers, lambda b: order(b, flash, uuid.uuid4().hex))
won = [o for o in orders if o]
assert len(won) == 1 and won[0]["total"] == 24.9
assert call("/items/" + str(iid))["stock"] == 1
call("/orders/" + str(won[0]["id"]) + "/CANCEL", seller, method="POST")
assert call("/items/" + str(iid))["stock"] == 2
assert order(buyers[0], flash, uuid.uuid4().hex)["total"] == 24.9
print("PASS 8 buyers, one flash slot, stock rollback and re-entry")
