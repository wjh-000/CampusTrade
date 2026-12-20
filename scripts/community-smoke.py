"""仅用于独立 MySQL 测试库，用 HTTP 复测校园、清仓及助手。"""
import time
import os
import uuid
from smoke import call, race, signup, prefix


admin = call("/auth/login", body=dict(username="admin", password=os.environ["ADMIN_PASSWORD"]))["token"]
seller, buyer, other = [signup(i) for i in range(3)]
school = "测试大学" + prefix
ids = []
for token in (seller, buyer):
    row = call("/me/enrollment", token, dict(school=school))
    ids.append(row["userId"])
    path = "/admin/enrollments/" + str(row["userId"])
    action = dict(decision="APPROVE", version=row["version"])
    call(path, other, action, "PATCH", (403,))
    call(path, admin, action, "PATCH")
    call(path, admin, action, "PATCH", (409,))
assert call("/admin/enrollments?state=VERIFIED", admin)["total"] >= 2
follow = "/community/follows/" + str(ids[0])
for _ in range(2):
    call(follow, buyer, method="PUT")
assert call("/community/follows", buyer)["total"] == 1
call("/community/wants", buyer, dict(keyword=prefix, category="BOOKS", budget=25))
wid = str(call("/community/wants?mine=true", buyer)["rows"][0]["id"])
form = dict(title=prefix+"教程", description="测试商品", category="BOOKS",
            quality="GOOD", location="西门", price=25, stock=1, cover="3")
one = call("/items", seller, form)
two = call("/items", seller, dict(form, title="教材配套习题", price=20))
# 等待异步投递后再取消关注或关闭求购。
for _ in range(120):
    if call("/notices/unread", buyer) >= 4:
        break
    time.sleep(.25)
assert call("/community/items?feed=MATCHES&wantedId="+wid, buyer)["total"] == 1
assert call("/community/items?feed=SCHOOL", buyer)["total"] == 2
assert call("/community/items?feed=FOLLOWING", buyer)["total"] == 2
call("/community/items?feed=SCHOOL", other, expect=(403,))
assert call("/notices/unread", buyer) == 4  # 核验、两次上新、一次求购匹配
call(follow, buyer, method="DELETE")
call("/community/wants/"+wid, buyer, method="DELETE")
assert call("/community/items?feed=FOLLOWING", buyer)["total"] == 0
print("PASS school approvals, isolation, follows, wants and notices")

suggestion = call("/assistant/listing", buyer,
                  dict(title=form["title"], category="BOOKS", quality="GOOD", facts="轻微折角"))
assert suggestion["estimate"] == 25 and "轻微折角" in suggestion["draft"]
assert call("/assistant/help", buyer, dict(question="怎么申请售后"))["topic"] == "售后"
print("PASS local assistant, comparable listing and support answer")

bundle = call("/bundles", seller, dict(title="毕业套装", itemIds=[two["id"],one["id"]],
              total=39, location="图书馆", days=3))
assert len(call("/bundles", buyer)["rows"][0]["lines"]) == 2
purchase = "/bundles/"+str(bundle["id"])+"/orders"
data = dict(expectedTotal=39, requestId=uuid.uuid4().hex)
actors = [buyer, other]
results = race(actors, lambda actor: call(purchase, actor, data, expect=(200,409)))
assert sum(r is not None for r in results) == 1
order = next(r for r in results if r)
winner = actors[results.index(order)]
assert call(purchase, winner, data)["id"] == order["id"]
assert len(call("/orders", winner)["rows"][0]["bundleLines"]) == 2
assert all(call("/items/"+str(row["id"]))["stock"] == 0 for row in (one, two))
call("/orders/"+str(order["id"])+"/CANCEL", winner, method="POST")
assert all(call("/items/"+str(row["id"]))["stock"] == 1 for row in (one, two))
call("/orders", other, dict(itemId=two["id"], expectedPrice=20, quantity=1, requestId=uuid.uuid4().hex))
call(purchase, buyer, dict(data, requestId=uuid.uuid4().hex), expect=(409,))
assert call("/items/"+str(one["id"]))["stock"] == 1
print("PASS bundle race, retry, full cancellation, rollback after partial stock loss")
