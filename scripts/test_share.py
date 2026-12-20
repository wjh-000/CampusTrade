"""无公网依赖的分享故障回归。运行 python scripts/test_share.py。"""
import json
from pathlib import Path
import tempfile
import time
import unittest
from unittest.mock import Mock, patch

import share
import tunnel


class SharingTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        for module in [share, tunnel]:
            work = patch.object(module, 'WORK', self.root)
            work.start()
            self.addCleanup(work.stop)

    def test_rotation(self):
        log = self.root/'tunnel.log'
        log.write_text('tunneled with tls termination, https://x.lhr.life\n'
                       'tunneled with tls termination, https://y.app.lhr.life\n')
        self.assertEqual(tunnel.public_url(), 'https://y.app.lhr.life')

    @patch('tunnel.open_tunnel')
    @patch('tunnel.public_url',return_value='https://a.lhr.life')
    @patch('tunnel.probe',return_value='instance-a')
    def test_only_verified_addresses(self, probe, url, launch):
        process = Mock()
        process.poll.return_value = None
        launch.return_value = process
        t = tunnel.Tunnel('http://local','instance-a')
        t.update(0)
        t.update(2)
        self.assertIsNone(t.url)
        t.update(4)
        self.assertEqual(t.url,url.return_value)
        url.return_value = 'https://b.lhr.life'
        t.update(6)
        self.assertIsNone(t.url)
        probe.return_value = 'instance-b'
        t.update(8)
        self.assertIsNone(t.url)
        probe.return_value = 'instance-a'
        t.update(18)
        self.assertEqual(t.url,url.return_value)
        process.poll.return_value = 1
        t.update(19)
        self.assertIsNone(t.url)
        t.update(20)
        self.assertEqual(launch.call_count,1)
        t.update(25)
        self.assertEqual(launch.call_count,2)

    @patch('tunnel.open_tunnel')
    @patch('tunnel.public_url',return_value='https://a.lhr.life')
    @patch('tunnel.probe',return_value=None)
    def test_running_ssh_but_dead_route(self, probe, url, launch):
        process = launch.return_value
        process.poll.return_value = None
        t = tunnel.Tunnel('http://local','instance-a')
        for tick in [0,2,4,14,24]:
            t.update(tick)
        self.assertIsNone(t.url)
        process.terminate.assert_called_once()
        t.update(31)
        self.assertEqual(launch.call_count,2)

    @patch('tunnel.open_tunnel')
    def test_switch_to_fallback(self, launch):
        log = self.root/'tunnel.log'
        log.write_text('CampusTrade route https://example.tunnelmole.net\n')
        self.assertEqual(tunnel.public_url(),'https://example.tunnelmole.net')
        launch.return_value.poll.return_value = 1
        t = tunnel.Tunnel('http://local','id',['tunnelmole','localhost'])
        t.update(0)
        t.update(1)
        t.update(7)
        launch.assert_called_with('http://local','localhost')

    @patch('share.shutil.which',return_value=None)
    def test_revoke(self, _):
        links = {'expires':'later'}
        expiry = time.time()+100
        share.publish(links,'test',expiry,'http://local','https://a.lhr.life',True)
        (self.root/'public.png').touch()
        share.publish(links,'test',expiry,'http://local',None,True)
        self.assertFalse((self.root/'public.png').exists())
        self.assertNotIn('public',json.loads((self.root/'links.json').read_text()))
        self.assertNotIn('a.lhr.life',(self.root/'current.js').read_text())


if __name__ == '__main__':
    unittest.main()
