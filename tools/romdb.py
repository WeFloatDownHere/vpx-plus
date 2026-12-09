import re, os, json, sys
root = sys.argv[1]
games = {}   # name -> parent or ""
sets = {}    # name -> list of [file, crc]
GD = re.compile(r'\bCORE_GAMEDEF(?:NVR90)?\s*\(\s*(\w+)\s*,\s*(\w+)\s*,')
GDNV = re.compile(r'\bCORE_GAMEDEFNV(?:R90)?\s*\(\s*(\w+)\s*,')
CD = re.compile(r'\bCORE_CLONEDEF\s*\(\s*(\w+)\s*,\s*(\w+)\s*,\s*(\w+)\s*,')
CDNV = re.compile(r'\bCORE_CLONEDEFNV\s*\(\s*(\w+)\s*,\s*(\w+)\s*,')
GX = re.compile(r'\bGAMEX?\s*\(\s*\d+\s*,\s*(\w+)\s*,\s*(\w+)\s*,')
RS = re.compile(r'\b(\w*ROMSTART\w*)\s*\(([^)]*)')
ROMSTART_PLAIN = re.compile(r'\bROM_START\s*\(\s*(\w+)\s*\)')
CRC = re.compile(r'"([^"]+)"[^"]*?CRC\(\s*([0-9a-fA-F]{1,8})\s*\)')
files = []
for d, _, fs in os.walk(root):
    for f in fs:
        if f.endswith('.c') or f.endswith('.h'): files.append(os.path.join(d, f))
blocks = []
DEF = re.compile(r'^[ \t]*#define[ \t]+(\w+)[ \t]+((?:[^\n]*\\\n)*[^\n]*)', re.M)
gdefs = {}
texts = {}
for p in files:
    s = open(p, encoding='latin-1').read()
    s = re.sub(r'/\*.*?\*/', '', s, flags=re.S)
    s = re.sub(r'//[^\n]*', '', s)
    texts[p] = s
    for m in DEF.finditer(s):
        gdefs.setdefault(m.group(1), m.group(2).replace('\\\n', ' '))
IDENT = re.compile(r'\b[A-Z_][A-Z0-9_]+\b')
def expand(t, depth=0):
    if depth > 4: return t
    def rep(m):
        b = gdefs.get(m.group(0))
        return ' ' + expand(b, depth + 1) + ' ' if b is not None and 'CRC' in expand_probe(b) else m.group(0)
    return IDENT.sub(rep, t)
def expand_probe(b):
    return b if 'CRC' in b else ' '.join(gdefs.get(x, '') for x in IDENT.findall(b))
for p in files:
    s = texts[p]
    s = re.sub(r'#define[^\n]*(\\\n[^\n]*)*', '', s)  # skip macro bodies
    for m in GD.finditer(s): games.setdefault(m.group(1)+'_'+m.group(2), '')
    for m in GDNV.finditer(s): games.setdefault(m.group(1), '')
    for m in CD.finditer(s): games[m.group(1)+'_'+m.group(2)] = m.group(1)+'_'+m.group(3)
    for m in CDNV.finditer(s): games[m.group(1)] = m.group(2)
    for m in GX.finditer(s):
        games.setdefault(m.group(1), '' if m.group(2) == '0' else m.group(2))
    # rom blocks: from each ROMSTART to next ROM_END / ROMEND
    for m in list(RS.finditer(s)) + list(ROMSTART_PLAIN.finditer(s)):
        if m.re is RS:
            args = [a.strip() for a in m.group(2).split(',')]
            cands = []
            if len(args) >= 2 and re.fullmatch(r'\w+', args[0]) and re.fullmatch(r'\w+', args[1]): cands.append(args[0] + '_' + args[1])
            if args and re.fullmatch(r'\w+', args[0]): cands.append(args[0])
        else:
            cands = [m.group(1)]
        e = re.search(r'\b\w*ROM_?END\b', s[m.end():])
        body = expand(s[m.start(): m.end() + (e.start() if e else 2000)])
        entries = [[f, c.lower().zfill(8)] for f, c in CRC.findall(body)]
        blocks.append((cands, entries))
for cands, entries in blocks:
    for c in cands:
        if c in games:
            if entries and c not in sets: sets[c] = entries
            break
out = {}
for g, par in games.items():
    out[g] = {'p': par} if par else {}
    if g in sets: out[g]['f'] = sets[g]
print(len(games), 'games', len(sets), 'with crcs', sum(1 for g in games if games[g]), 'clones', file=sys.stderr)
for k in ['afm_113', 'afm_113b', 'mm_109c', 'tz_94h', 'sttng_l7', 'bop_l7', 'xenon', 'eatpm_l4', 'ij_l7', 'tom_13', 'mb_10', 'gw_l5', 'dm_h6', 'term2', 'mav_402']:
    print(k, json.dumps(out.get(k))[:200], file=sys.stderr)
json.dump(out, open(sys.argv[2], 'w'), separators=(',', ':'), sort_keys=True)
