src=open('tools/sonda.py').read().split('for q in [')[0]; exec(src)
def rep(nm,r):
    sec=[runs((x.get('title') or {})) for x in walk(r,'musicCarouselShelfBasicHeaderRenderer',[])]
    n=sum(len(walk(r,k,[])) for k in('musicTwoRowItemRenderer','musicResponsiveListItemRenderer','musicNavigationButtonRenderer'))
    print('P0',nm,'HTTP',r.get('_http',200),'itens',n,'secoes',sec[:12],'pede login',bool(walk(r,'signInEndpoint',[])))
for b in ['FEmusic_home','FEmusic_explore','FEmusic_new_releases','FEmusic_charts','FEmusic_moods_and_genres','FEmusic_library_landing']:
    rep(b,post('browse',W,dict(browseId=b,**({'formData':{'selectedValues':['BR']}} if 'charts' in b else {})),WU))
