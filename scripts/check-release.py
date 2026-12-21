"""只允许与候选版本精确匹配、且来自原仓库 main 推送的成功验收。"""
import json
import re
import sys
from urllib.request import urlopen

repo = "wjh-000/CampusTrade"
sha = sys.argv[1]
if not re.fullmatch("[0-9a-f]{40}", sha):
    sys.exit("Invalid commit")
url = (f"https://api.github.com/repos/{repo}/actions/workflows/compose.yml/runs"
       f"?head_sha={sha}&branch=main&event=push&per_page=1")
with urlopen(url, timeout=20) as response:
    runs = json.load(response)["workflow_runs"]
if not runs or runs[0]["head_sha"] != sha or runs[0]["conclusion"] != "success" or runs[0]["head_repository"]["full_name"] != repo:
    sys.exit("Waiting for successful Docker integration")
