# Counts freely licensed photos that may show Japanese pedestrian signals. Metadata only, a few requests.
import json, time, urllib.parse, urllib.request
UA = "KapamilyaSerenaMaps-research/1.0 (+https://github.com/kapamilya-shinji/serena)"
def get(url):
    time.sleep(1.2)
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": UA}), timeout=30) as r: return json.load(r)
def commons(**p):
    return get("https://commons.wikimedia.org/w/api.php?" + urllib.parse.urlencode({"format": "json", "action": "query", **p}))
out = []
def tryit(name, f):
    try: out.append(f"== {name}\n{f()}")
    except Exception as e: out.append(f"== {name}\nFAILED {e}")
def cats(q):
    r = commons(list="search", srsearch=q, srnamespace=14, srlimit=40)
    return "\n".join(x["title"] for x in r["query"]["search"])
for q in ["pedestrian traffic lights Japan", "traffic lights in Japan", "歩行者用信号機", "pedestrian signals Japan"]: tryit("cats " + q, lambda q=q: cats(q))
def files(q):
    r = commons(list="search", srsearch=q, srnamespace=6, srlimit=60, srinfo="totalhits")
    return str(r["query"]["searchinfo"]["totalhits"]) + "\n" + "\n".join(x["title"] for x in r["query"]["search"])
for q in ["歩行者用信号機", "歩行者信号", "pedestrian traffic light Japan", 'deepcat:"Traffic lights in Japan"', 'deepcat:"Pedestrian traffic lights in Japan"', 'incategory:"Pedestrian traffic lights in Japan"']: tryit("files " + q, lambda q=q: files(q))
def ov(q):
    r = get("https://api.openverse.org/v1/images/?" + urllib.parse.urlencode({"q": q, "page_size": 20, "license_type": "all"}))
    return str(r["result_count"]) + "\n" + "\n".join(f'{x["title"]} | {x["license"]} | {x["source"]} | {x["foreign_landing_url"]}' for x in r["results"])
for q in ["歩行者用信号", "歩行者信号", "japan pedestrian signal", "japan crosswalk traffic light tokyo"]: tryit("openverse " + q, lambda q=q: ov(q))
open("res/photos.txt", "w").write("\n".join(out))
