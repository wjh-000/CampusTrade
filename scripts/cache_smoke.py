"""用 qa.py cache 启动。演示 32 次同商品读取、卖家改价、空值缓存和管理员权限。"""
from smoke import call, race, signup

assert call("/config")["demo"], "仅允许一次性本机演示库"
admin = call("/auth/login", body={"username": "admin", "password": "Campus@123"})["token"]
seller = signup(0)
call("/admin/cache", expect=(401,))
call("/admin/cache", seller, expect=(403,))
print("PASS 权限检查，游客 401，普通用户 403，管理员可读取汇总")

form = dict(title="缓存演示教材", description="本机演示", price=100, stock=1,
            category="BOOKS", quality="GOOD", location="东门", cover="3")
item = call("/items", seller, form)
path = "/items/" + str(item["id"])


def metrics():
    sample = call("/admin/cache", admin)
    assert sample["backend"] == "Caffeine"
    return sample["detail"]


start = metrics()
responses = race(range(32), lambda _: call(path))
assert all(row["price"] == 100 for row in responses)
end = metrics()
assert end["loads"] - start["loads"] == 1, end
assert end["hits"] - start["hits"] == 31, end
print("PASS 32 个并发读取全部成功，商品详情回源 1 次，内容命中 31 次，卖家状态另行校验")

call(path, seller, {**form, "price": 80, "version": item["version"]}, "PUT")
assert call(path)["price"] == call(path)["price"] == 80
edited = metrics()
assert edited["loads"] == end["loads"] + 1
assert edited["hits"] == end["hits"] + 1
print("PASS 从 100 元改为 80 元，下一次展示新价，再次读取命中")

call(path + "?active=false", seller, method="PATCH")
for _ in range(2):
    call(path, expect=(404,))
hidden = metrics()
assert hidden["negativeHits"] == edited["negativeHits"] + 1
assert hidden["loads"] == edited["loads"] + 1
call(path + "?active=true", seller, method="PATCH")
assert call(path)["price"] == 80
assert metrics()["loads"] == hidden["loads"] + 1
print("PASS 下架后连续查两次只有一次回源，重新上架后即时可见")
