"""仅对隔离验收库执行。验证媒体、搜索、审计、规则复核及交易核对。"""
import os
import struct
import zlib
import json
from urllib.request import Request, urlopen
from urllib.parse import quote
from smoke import base, call, signup, prefix

seller, buyer = signup(0), signup(1)
admin = call('/auth/login', body=dict(username='admin', password=os.environ['ADMIN_PASSWORD']))['token']


def chunk(tag, data):
    return struct.pack('>I', len(data)) + tag + data + struct.pack('>I', zlib.crc32(tag+data))


# 不依赖外部图片资源。
png = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', 2, 2, 8, 2, 0, 0, 0))
png += chunk(b'IDAT', zlib.compress((b'\0'+b'\x11\x33\xff'*2)*2)) + chunk(b'IEND', b'')


def upload(path):
    data = b'--campus\r\nContent-Disposition: form-data; name="file"; filename="a.png"\r\n'
    data += b'Content-Type: image/png\r\n\r\n'+png+b'\r\n--campus--\r\n'
    req = Request(base+path, data, headers={'Authorization': 'Bearer '+seller,
                  'Content-Type': 'multipart/form-data; boundary=campus'})
    with urlopen(req, timeout=15) as r:
        return json.load(r)['data']


upload('/me/avatar')
with urlopen(Request(base+'/me/avatar', headers={'Authorization': 'Bearer '+seller}), timeout=10) as r:
    assert r.read().startswith(png[:8])
photo = upload('/photos')
with urlopen(base+'/photos/'+photo, timeout=10) as r:
    assert r.read().startswith(png[:8])
form = dict(title=prefix+'蓝色平板', description='全新但严重划痕，请先付定金', price=210, stock=2,
            category='DIGITAL', quality='NEW', location='东门', cover=photo)
row = call('/items', seller, form)
assert call('/assistant/vision?photoId='+photo, seller, method='POST')['category'] == 'DIGITAL'
call('/assistant/vision?photoId='+photo, buyer, method='POST', expect=(404,))
query = quote('300元以内适合考研的平板')
assert row['id'] in [r['id'] for r in call('/items/discover?q='+query)['rows']]
assert form['title'] in call('/items/suggest?q='+quote(prefix))
assert not call('/items/discover?q='+quote('100元以内平板'))['total']
assert call('/admin/hints', admin)[0]['id'] == row['id']
call('/admin/checks', buyer, expect=(403,))
call('/admin/cache', expect=(401,))
call('/admin/cache', buyer, expect=(403,))
before = call('/admin/cache', admin)
assert before['backend'] == 'Redis'
detail = '/items/' + str(row['id'])
for _ in range(2):
    assert call(detail)['price'] == 210
after = call('/admin/cache', admin)
assert after['detail']['hits'] > before['detail']['hits']
assert after['detail']['errors'] == before['detail']['errors']
print("PASS Redis-backed detail hit, administrator-only statistics")
for enabled in (False, True):
    call('/admin/users/batch', admin, dict(ids=[row['sellerId']], enabled=enabled))
assert len(call('/admin/audit', admin)['rows']) >= 2
assert len(call('/admin/insights?from=2025-01-01&to=2025-01-02', admin)['days']) == 2
report = call('/admin/checks?refresh=true', admin)
assert sum(report['issues'].values()) == 0, report
print("PASS media readback, image match, smart search, moderation, batch, audit and reconciliation")
