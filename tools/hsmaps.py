# Builds a compact high-score map file from pinmame-nvram-maps (ODbL v1.0, (c) Tom Collins and contributors).
import json, sys, os, re
src = sys.argv[1]; out = sys.argv[2]
def num(v):
    if isinstance(v, str): return int(v, 16) if v.lower().startswith('0x') else int(v)
    return v
idx = json.load(open(os.path.join(src, 'index.json')))
platforms = {}
for f in os.listdir(os.path.join(src, 'platforms')):
    p = json.load(open(os.path.join(src, 'platforms', f)))
    regs = []
    for r in p['memory_layout']:
        if r['type'] == 'nvram':
            regs.append([num(r['address']), num(r['size']), r.get('nibble', 'both')])
    platforms[f[:-5]] = {'e': p.get('endian', 'big'), 'r': regs}
maps = []; mapidx = {}; roms = {}
def sub(d, i, step):
    o = {'enc': d['encoding']}
    if 'start' in d: o['s'] = num(d['start']) + i * step
    if 'offsets' in d: o['o'] = [num(x) + (0 if 'start' in d else i * step) for x in d['offsets']]
    for k, kk in (('length','l'),('scale','x'),('endian','e'),('nibble','n'),('null','z'),('mask','m'),('default','d')):
        if k in d: o[kk] = num(d[k]) if k in ('length','mask') else d[k]
    return o
for rom, path in idx.items():
    if rom.startswith('_'): continue
    if path not in mapidx:
        m = json.load(open(os.path.join(src, path)))
        md = m['_metadata']
        hs = []
        for h in m.get('high_scores', []):
            rep = h.get('repeat', {'count': 1, 'step': 0})
            for i in range(rep['count']):
                if 'score' not in h: continue
                e = {'lb': (h.get('short_label') or h.get('label', '')).replace('{#}', str(i + 1)), 'sc': sub(h['score'], i, rep['step'])}
                if 'initials' in h: e['in'] = sub(h['initials'], i, rep['step'])
                hs.append(e)
        if not hs: mapidx[path] = -1; continue
        entry = {'p': md['platform'], 'hs': hs}
        gs = m.get('game_state') or {}
        sc = gs.get('scores') or []
        if sc and 'game_over' in gs:
            g = {'sc': [sub(x, 0, 0) for x in sc], 'go': sub(gs['game_over'], 0, 0)}
            if gs['game_over'].get('invert'): g['go']['inv'] = True
            if 'player_count' in gs: g['pc'] = sub(gs['player_count'], 0, 0)
            if 'current_player' in gs:
                g['cp'] = sub(gs['current_player'], 0, 0)
                if 'offset' in gs['current_player']: g['cp']['off'] = num(gs['current_player']['offset'])
            entry['gs'] = g
        if 'volume' in gs and gs['volume'].get('encoding') in ('int', 'bcd'):
            vd = sub(gs['volume'], 0, 0)
            vd['min'] = num(gs['volume'].get('min', 0)); vd['max'] = num(gs['volume'].get('max', 31))
            entry['vol'] = vd
        if 'char_map' in md: entry['cm'] = md['char_map']
        mapidx[path] = len(maps); maps.append(entry)
    if mapidx[path] >= 0: roms[rom] = mapidx[path]
json.dump({'license': 'High score locations from pinmame-nvram-maps, Open Data Commons ODbL v1.0, (c) Tom Collins and contributors, https://github.com/tomlogic/pinmame-nvram-maps',
           'platforms': platforms, 'maps': maps, 'roms': roms}, open(out, 'w'), separators=(',', ':'))
print(len(maps), 'maps', len(roms), 'roms', os.path.getsize(out), 'bytes')
