"""本机演练，不开放公网。测试与手动使用同一套启动参数。"""
from pathlib import Path
import os
import secrets
import socket
import subprocess
import sys
import time
from urllib.request import urlopen

from share import java_binary

root = Path(__file__).resolve().parents[1]
test = "--test" in sys.argv
os.environ["NO_PROXY"] = "127.0.0.1,localhost"
jar = root / "campus-trade.jar"
if not jar.exists():
    jar = root / "target/campus-trade.jar"
if not jar.exists():
    sys.exit("请先运行 build.cmd 或解压带 JAR 的交付包。")
with socket.socket() as sock:
    sock.bind(("127.0.0.1", 0 if test else 18083))
    port = str(sock.getsockname()[1])
url = "http://127.0.0.1:" + port
env = {k: v for k, v in os.environ.items() if not k.startswith(("TRADE_", "SPRING_", "SERVER_"))}
env.update(REGISTRATION_CODE=secrets.token_urlsafe(18), ADMIN_PASSWORD=secrets.token_hex(24),
           JWT_SECRET=secrets.token_hex(32))
app = subprocess.Popen([java_binary(), "-Xmx512m", "-jar", str(jar), "--spring.profiles.active=local,preview",
                        "--server.port=" + port], cwd=root, env=env)
try:
    for i in range(120):
        if app.poll() is not None:
            sys.exit("启动失败，请检查端口或上面的错误提示。")
        try:
            with urlopen(url + "/readyz", timeout=2) as response:
                if response.status == 204:
                    break
        except OSError:
            pass
        time.sleep(1)
    else:
        sys.exit("未能在规定时间内启动。")
    if test:
        from pilot_smoke import check
        check(port, env["REGISTRATION_CODE"])
    else:
        print("本机试用已就绪，关闭窗口或按 Ctrl+C 后本次数据清空。")
        print("浏览器打开", url)
        print("注册邀请码", env["REGISTRATION_CODE"])
        app.wait()
except KeyboardInterrupt:
    pass
finally:
    if app.poll() is None:
        app.terminate()
        try:
            app.wait(timeout=15)
        except subprocess.TimeoutExpired:
            app.kill()
            app.wait()
