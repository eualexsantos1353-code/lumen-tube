import json,sys
src=open('tools/sonda.py').read().split('for q in [')[0]; exec(src)
def skel(o,d=0,mx=9):
    if d>mx: return '…'
    if isinstance(o,dict):
        return {k:skel(v,d+1,mx) for k,v in o.items() if k not in('trackingParams','clickTrackingParams','menu','accessibility','accessibilityData','loggingContext','accessibilityPauseData','accessibilityPlayData','icon','iconColor','playIcon','pauseIcon','overlay','playNavigationEndpoint','badges','loggingDirectives','rowSharingConfig','serviceTrackingParams')}
    if isinstance(o,list): return [skel(x,d+1,mx) for x in o[:2]]+([f'+{len(o)-2}'] if len(o)>2 else [])
    return o if not isinstance(o,str) else o[:70]
def show(t,o,mx=14): print('#####',t); print(json.dumps(skel(o,0,mx),ensure_ascii=False)[:6000])
P={'songs':"EgWKAQIIAWoKEAkQBRAKEAMQBA==",'albums':"EgWKAQIYAWoKEAkQChAFEAMQBA==",'artists':"EgWKAQIgAWoKEAkQChAFEAMQBA==",'playlists':"Eg-KAQwIABAAGAAgACgBMABqChAEEAMQCRAFEAo="}
ids={}
for k,p in P.items():
    s=post('search',W,dict(query='J Balvin',params=p),WU); it=walk(s,'musicResponsiveListItemRenderer',[]); print(k,len(it),s.get('_http'),s.get('_t'))
    if it: show('busca '+k,it[0]); ids[k]=[x for x in walk(it[0],'browseId',[])]
print(ids)
s=post('search',W,dict(query='J Balvin'),WU); show('busca tudo',walk(s,'sectionListRenderer',[])[:1],8)
a=post('browse',W,dict(browseId=[x for x in ids['artists'] if x.startswith('UC')][0]),WU)
show('artista cab',a.get('header'))
for c in walk(a,'sectionListRenderer',[])[0]['contents']:
    k=list(c)[0]; v=c[k]; t=runs((v.get('title') or {})) or runs(((v.get('header') or {}).get('musicCarouselShelfBasicHeaderRenderer') or {}).get('title')); print('SECAO',k,t,len(v.get('contents',[])))
show('artista musica',walk(a,'musicShelfRenderer',[])[:1],12); show('artista carrossel',walk(a,'musicTwoRowItemRenderer',[])[:1]); show('mais musicas',[x.get('bottomEndpoint') for x in walk(a,'musicShelfRenderer',[])])
al=[x for x in ids['albums'] if x.startswith('MPRE')][0]; b=post('browse',W,dict(browseId=al),WU)
show('album cab',walk(b,'musicResponsiveHeaderRenderer',[])[:1]); show('album faixa',walk(b,'musicShelfRenderer',[])[:1],12)
pl=[x for x in ids['playlists'] if x.startswith('VL')][0]; c=post('browse',W,dict(browseId=pl),WU); show('playlist cab',walk(c,'musicResponsiveHeaderRenderer',[])[:1]); q=walk(c,'musicPlaylistShelfRenderer',[]); show('playlist faixa',q[:1],12); print('cont',[json.dumps(x)[:300] for x in walk(c,'continuationItemRenderer',[])][:1],[str(x)[:200] for x in walk(c,'continuations',[])][:1])
v=post('search',W,dict(query='LA CANCION J Balvin',params="EgWKAQIIAWoKEAkQBRAKEAMQBA=="),WU); vid=walk(v,'videoId',[])[0]
n=post('next',W,dict(videoId=vid,playlistId='RDAMVM'+vid,isAudioOnly=True,enablePersistentPlaylistPanel=True),WU); r=walk(n,'playlistPanelVideoRenderer',[]); print('radio',len(r)); show('radio',r[1:2])
