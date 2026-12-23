import json,urllib.request,urllib.parse,sys
def post(ep,client,body,ua,host="music.youtube.com",hdr={}):
    b=dict(context=dict(client=client),**body)
    r=urllib.request.Request(f"https://{host}/youtubei/v1/{ep}?prettyPrint=false",json.dumps(b).encode(),{"Content-Type":"application/json","User-Agent":ua,"Origin":"https://music.youtube.com",**hdr})
    try: return json.load(urllib.request.urlopen(r,timeout=25))
    except urllib.error.HTTPError as e: return {"_http":e.code,"_t":e.read()[:300].decode(errors='replace')}
W=dict(clientName="WEB_REMIX",clientVersion="1.20261201.01.00",hl="pt",gl="BR"); WU="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
A=dict(clientName="ANDROID_MUSIC",clientVersion="7.21.50",hl="pt",gl="BR",androidSdkVersion=30,osName="Android",osVersion="11"); AU="com.google.android.apps.youtube.music/7.21.50 (Linux; U; Android 11) gzip"
def walk(o,k,out):
    if isinstance(o,dict):
        for a,b in o.items():
            if a==k: out.append(b)
            walk(b,k,out)
    elif isinstance(o,list):
        for x in o: walk(x,k,out)
    return out
def runs(o): return "".join(r.get("text","") for r in (o or {}).get("runs",[]))
for q in ["Evidências Chitãozinho & Xororó","Shape of You Ed Sheeran","Blinding Lights The Weeknd","Ai Se Eu Te Pego Michel Teló","Despacito Luis Fonsi"]:
    print("=====",q)
    s=post("search",W,dict(query=q,params="EgWKAQIIAWoKEAkQBRAKEAMQBA=="),WU)
    it=walk(s,"musicResponsiveListItemRenderer",[])
    if not it: print("busca",str(s)[:400]); continue
    cols=[runs(c["musicResponsiveListItemFlexColumnRenderer"].get("text")) for c in it[0]["flexColumns"]]
    vid=walk(it[0],"videoId",[])[0]; mt=walk(it[0],"musicVideoType",[])
    print(len(it),vid,cols,mt[:1])
    n=post("next",W,dict(videoId=vid,playlistId="RDAMVM"+vid,isAudioOnly=True,enablePersistentPlaylistPanel=True,tunerSettingValue="AUTOMIX_SETTING_NORMAL"),WU)
    pr=walk(n,"playlistPanelRenderer",[]); c0=pr[0]["contents"][0] if pr else {}
    print("item0",list(c0)); cp=walk(c0,"counterpart",[])
    for c in (cp[0] if cp else []):
        r=c["counterpartRenderer"]["playlistPanelVideoRenderer"]; print("clipe",r["videoId"],runs(r["title"]),runs(r.get("lengthText")),"map",json.dumps(c.get("segmentMap"))[:300])
    print("dur",[runs(x) for x in walk(c0,"lengthText",[])])
    br=[x for x in walk(n,"browseId",[]) if x.startswith("MPLY")]; print("letra id",br[:1])
    if br:
        for nm,cl,ua,h in (("AND",A,AU,"music.youtube.com"),("WEB",W,WU,"music.youtube.com")):
            l=post("browse",cl,dict(browseId=br[0]),ua,h); t=walk(l,"timedLyricsData",[]); d=walk(l,"musicDescriptionShelfRenderer",[])
            print(nm,l.get("_http"),"timed",len(t[0]) if t else 0,{k:(v if k!='lyricLine' else len(v)) for k,v in t[0][1].items()} if t else "","plain",len(runs(d[0].get("description"))) if d else 0,"fonte",walk(l,"sourceMessage",[])[:1],[runs(x.get("footer")) for x in d][:1])
    u="https://lrclib.net/api/search?"+urllib.parse.urlencode(dict(track_name=cols[0],artist_name=cols[1].split(" • ")[0]))
    try:
        L=json.load(urllib.request.urlopen(urllib.request.Request(u,headers={"User-Agent":"LumenProva/1.0"}),timeout=40)); sy=[x for x in L if x.get("syncedLyrics")]
        print("LRCLIB",len(L),"sync",len(sy),[(x["duration"],len(x["syncedLyrics"].splitlines())) for x in sy[:4]],"tem palavra",any("<0" in x["syncedLyrics"] for x in sy))
    except Exception as e: print("LRCLIB",e)
