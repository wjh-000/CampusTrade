"""仅用于独立测试库。真实 HTTP 验证报价、并发核验、库存与提醒。"""
import uuid
from smoke import call, race, signup, prefix

seller, buyer, next_buyer = [signup(i) for i in range(3)]
form = dict(title=prefix+"台灯", description="测试商品", category="LIFE",
            quality="GOOD", location="东门", price=35, stock=1, cover="3")
call("/community/wants", buyer, dict(keyword=prefix, category="LIFE", budget=30))
item = call("/items", seller, form)
key = str(item["id"])
call("/items/"+key, seller, dict(form, price=30, version=0), "PUT")
assert call("/notices", buyer)["rows"][0]["itemId"] == item["id"]
assert call("/showcase?seller="+str(item["sellerId"]), buyer)["total"] == 1
bid = call("/bids", buyer, dict(itemId=item["id"], amount=20))
path = "/bids/"+str(bid["id"])
call(path, seller, dict(action="COUNTER", amount=25, revision=0), "PATCH")
call(path, buyer, dict(action="ACCEPT", revision=1), "PATCH")
data = dict(requestId=uuid.uuid4().hex, itemId=item["id"], quantity=1, expectedPrice=30, bidId=bid["id"])
order = call("/orders", buyer, data)
assert order["total"] == 25 and call("/orders", buyer, data)["id"] == order["id"]
assert call("/bids", seller)["rows"][0]["state"] == "USED"
assert call("/waiting/"+key+"?join=true", next_buyer, method="PUT") == 1
call("/orders/"+str(order["id"])+"/CANCEL", buyer, method="POST")
assert call("/notices", next_buyer)["rows"][0]["itemId"] == item["id"]
assert call("/waiting/"+key, next_buyer) == 0
print("PASS linked wanted alert, seller, bid checkout, stock release and waiting list")

order = call("/orders", next_buyer, dict(requestId=uuid.uuid4().hex, itemId=item["id"], quantity=1, expectedPrice=30))
path = "/orders/"+str(order["id"])
call(path+"/ACCEPT", seller, method="POST")
call(path+"/extension", seller, dict(action="REQUEST", revision=0), "PATCH")
call(path+"/extension", next_buyer, dict(action="APPROVE", revision=1), "PATCH")
call(path, buyer, expect=(403,))
code = call(path+"/pickup", next_buyer, method="POST")
call(path+"/COMPLETE", next_buyer, method="POST", expect=(409,))
results = race([seller]*2, lambda actor: call(path+"/pickup", actor, dict(digits=code["digits"]), "PUT", (200,409)))
assert results.count(True) == 1 and results.count(None) == 1
call(path+"/COMPLETE", next_buyer, method="POST")
assert len(call(path, next_buyer)["events"]) == 6
print("PASS extension, QR digits, concurrent single use and order timeline")
