"""从 Surefire 和 JaCoCo 的原始报告生成简短验收记录，拒绝未运行或跳过的指定套件。"""
import argparse
from pathlib import Path
from xml.etree import ElementTree as ET

target = Path(__file__).resolve().parents[1] / "target"
parser = argparse.ArgumentParser()
parser.add_argument("--redis", action="store_true", help="要求独立 Redis 7 集成测试也通过")
args = parser.parse_args()
suites = ["CacheRaceTest", "MarketCacheTest"]
if args.redis:
    suites.append("MarketRedisIT")

print("## 商品缓存验证\n")
for suite in suites:
    path = target / "surefire-reports" / f"TEST-cn.campustrade.catalog.{suite}.xml"
    summary = ET.parse(path).getroot()
    total = int(summary.attrib["tests"])
    if not total or any(int(summary.attrib[k]) for k in ("errors", "failures", "skipped")):
        raise SystemExit(f"{suite} 未完整通过")
    print(f"- {suite} 通过 {total} 项")

print("\n| Java 源文件 | 已执行行 / 可执行行 | 行覆盖率 |\n|---|---:|---:|")
report = ET.parse(target / "site" / "jacoco" / "jacoco.xml")
for name in ("MarketCache.java", "MarketStore.java"):
    line = report.find(f".//package[@name='cn/campustrade/catalog']/sourcefile[@name='{name}']/counter[@type='LINE']")
    if line is None:
        raise SystemExit(f"缺少 {name} 覆盖率数据")
    covered = int(line.attrib["covered"])
    total = covered + int(line.attrib["missed"])
    print(f"| {name} | {covered} / {total} | {covered / total:.1%} |")
print("\n只统计这两个源文件。命中缓存的请求仍需核验卖家状态。")
