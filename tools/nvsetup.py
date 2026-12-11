# Compact data for VPX Plus "machine setup": volume and Free Play locations plus the checksum / mirror rules that
# keep a patched .nv valid. From pinmame-nvram-maps (ODbL v1.0, Tom Collins and contributors).
import json, os, sys
src, out = sys.argv[1], sys.argv[2]
def num(v):
    if isinstance(v, str): return int(v, 16) if v.lower().startswith('0x') else int(v)
    return v
idx = json.load(open(os.path.join(src, 'index.json')))
plats = {}
for f in os.listdir(os.path.join(src, 'platforms')):
    p = json.load(open(os.path.join(src, 'platforms', f)))
    regs = [[num(r['address']), num(r['size']), r.get('nibble', 'both')] for r in p['memory_layout'] if r['type'] == 'nvram']
    plats[f[:-5]] = {'e': p.get('endian', 'big'), 'r': regs}
maps, mapidx, roms = [], {}, {}
def rng(d):
    s = num(d['start'])
    e = num(d['end']) if 'end' in d else s + num(d.get('length', 1)) - 1
    return s, e
for rom, path in idx.items():
    if rom.startswith('_'): continue
    if path not in mapidx:
        m = json.load(open(os.path.join(src, path)))
        md = m['_metadata']
        val = md.get('validation') or {}
        sums = []
        for c in val.get('checksum', []):
            rep = c.get('repeat', {'count': 1, 'step': 0})
            for i in range(rep['count']):
                s, e = rng(c); s += i * rep['step']; e += i * rep['step']
                o = {'s': s, 'e': e, 'b': c.get('bits', 8), 'c': bool(c.get('complement'))}
                if 'checksum' in c: o['at'] = num(c['checksum']) + i * rep['step']
                sums.append(o)
        mirrors = []
        for mi in val.get('mirror', []):
            rep = mi.get('repeat', {'count': 1, 'step': 0})
            for i in range(rep['count']):
                base = num(mi.get('start', 0)) + i * rep['step']
                mirrors.append({'o': [base + num(x) for x in mi['offsets']], 'l': num(mi['length'])})
        e = {'p': md['platform'], 'sum': sums}
        if mirrors: e['mir'] = mirrors
        gs = m.get('game_state') or {}
        v = gs.get('volume')
        if v and v.get('encoding') == 'int' and 'start' in v:
            e['vol'] = {'s': num(v['start']), 'l': num(v.get('length', 1)), 'min': num(v.get('min', 0)), 'max': num(v.get('max', 31))}
        values = md.get('values') or {}
        for sec in (m.get('adjustments') or {}).values():
            for d in sec.values():
                if isinstance(d, dict) and d.get('label', '').strip().lower() == 'free play' and d.get('encoding') == 'enum' and 'start' in d:
                    vals = d['values'] if isinstance(d['values'], list) else values.get(d['values'], [])
                    yes = next((i for i, x in enumerate(vals) if str(x).strip().lower() in ('yes', 'on')), None)
                    if yes is not None:
                        e['free'] = {'s': num(d['start']), 'l': num(d.get('length', 1)), 'v': yes}
        # only the checksums and mirrors that cover what VPX Plus writes
        touched = []
        for k in ('vol', 'free'):
            if k in e: touched += list(range(e[k]['s'], e[k]['s'] + e[k]['l']))
        e['sum'] = [c for c in sums if any(c['s'] <= a <= c['e'] for a in touched)]
        if 'mir' in e:
            e['mir'] = [mi for mi in e['mir'] if any(o <= a < o + mi['l'] for o in mi['o'] for a in touched)]
            if not e['mir']: del e['mir']
        if ('vol' not in e and 'free' not in e) or not e['sum']:
            mapidx[path] = -1; continue
        mapidx[path] = len(maps); maps.append(e)
    if mapidx[path] >= 0: roms[rom] = mapidx[path]
json.dump({'license': 'From pinmame-nvram-maps, ODbL v1.0, (c) Tom Collins and contributors', 'platforms': plats, 'maps': maps, 'roms': roms},
          open(out, 'w'), separators=(',', ':'))
print(len(maps), 'maps', len(roms), 'roms', sum('vol' in m for m in maps), 'with volume', sum('free' in m for m in maps), 'with free play', os.path.getsize(out))
