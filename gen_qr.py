import sys

def gf_mul(a, b):
    res = 0
    while b:
        if b & 1:
            res ^= a
        a <<= 1
        if a & 0x100:
            a ^= 0x11D
        b >>= 1
    return res

def rs_generator_poly(deg):
    g = [1]
    alpha = 1
    for _ in range(deg):
        # multiply g by (x - alpha) = (x + alpha) in GF(256)
        ng = [0] * (len(g) + 1)
        for i, c in enumerate(g):
            ng[i] ^= c
            ng[i + 1] ^= gf_mul(c, alpha)
        g = ng
        alpha = gf_mul(alpha, 2)
    return g

def rs_encode(data, ec_count):
    g = rs_generator_poly(ec_count)
    rem = list(data) + [0] * ec_count
    for i in range(len(data)):
        coef = rem[i]
        if coef != 0:
            for j in range(len(g)):
                rem[i + j] ^= gf_mul(g[j], coef)
    return rem[len(data):]

def format_bits(ec_bits, mask):
    data = (ec_bits << 3) | mask
    rem = data << 10
    for i in range(14, 9, -1):
        if (rem >> i) & 1:
            rem ^= 0x537 << (i - 10)
    return ((data << 10) | rem) ^ 0x5412

def make_qr_v3m(text):
    raw = text.encode('utf-8')
    assert len(raw) <= 42, f"Too long for V3-M: {len(raw)}"
    # Build bit stream: mode 0100 + len (8 bits) + data + terminator
    bits = []
    def push(val, n):
        for i in range(n - 1, -1, -1):
            bits.append((val >> i) & 1)
    push(0b0100, 4)
    push(len(raw), 8)
    for b in raw:
        push(b, 8)
    # Terminator (up to 4 zeros)
    total_data_bits = 44 * 8
    term = min(4, total_data_bits - len(bits))
    push(0, term)
    # Pad to byte boundary
    while len(bits) % 8 != 0:
        bits.append(0)
    # Convert to bytes
    data_cw = []
    for i in range(0, len(bits), 8):
        val = 0
        for j in range(8):
            val = (val << 1) | bits[i + j]
        data_cw.append(val)
    # Pad codewords
    pads = [0xEC, 0x11]
    pi = 0
    while len(data_cw) < 44:
        data_cw.append(pads[pi])
        pi ^= 1
    ec_cw = rs_encode(data_cw, 26)
    all_cw = data_cw + ec_cw
    assert len(all_cw) == 70

    # Verify RS remainder is all zero
    check = rs_encode(all_cw, 26)
    # Actually verify by evaluating polynomial at alpha^0..alpha^25
    for k in range(26):
        a = 1
        for _ in range(k):
            a = gf_mul(a, 2)
        val = 0
        for c in all_cw:
            val = gf_mul(val, a) ^ c
        assert val == 0, f"RS check failed at k={k}"

    N = 29
    grid = [[None] * N for _ in range(N)]
    is_func = [[False] * N for _ in range(N)]

    def set_func(r, c, v):
        grid[r][c] = v
        is_func[r][c] = True

    def place_finder(r0, c0):
        for dr in range(-1, 8):
            for dc in range(-1, 8):
                r, c = r0 + dr, c0 + dc
                if 0 <= r < N and 0 <= c < N:
                    if 0 <= dr <= 6 and 0 <= dc <= 6:
                        v = (dr in (0, 6) or dc in (0, 6) or (2 <= dr <= 4 and 2 <= dc <= 4))
                    else:
                        v = False
                    set_func(r, c, v)

    place_finder(0, 0)
    place_finder(0, N - 7)
    place_finder(N - 7, 0)

    # Alignment pattern at (22, 22)
    for dr in range(-2, 3):
        for dc in range(-2, 3):
            v = (max(abs(dr), abs(dc)) != 1)
            set_func(22 + dr, 22 + dc, v)

    # Timing patterns
    for i in range(8, N - 8):
        v = (i % 2 == 0)
        set_func(6, i, v)
        set_func(i, 6, v)

    # Dark module
    set_func(4 * 3 + 9, 8, True)

    # Reserve format areas
    for i in range(9):
        if i != 6:
            is_func[8][i] = True
            is_func[i][8] = True
    for i in range(8):
        is_func[8][N - 1 - i] = True
    for i in range(7):
        is_func[N - 1 - i][8] = True

    # Place data + EC bits + 7 remainder zero bits
    stream = []
    for cw in all_cw:
        for i in range(7, -1, -1):
            stream.append((cw >> i) & 1)
    stream.extend([0] * 7)

    idx = 0
    col = N - 1
    up = True
    while col > 0:
        if col == 6:
            col -= 1
        rows = range(N - 1, -1, -1) if up else range(N)
        for r in rows:
            for dc in (0, -1):
                c = col + dc
                if not is_func[r][c]:
                    grid[r][c] = bool(stream[idx])
                    idx += 1
        col -= 2
        up = not up
    assert idx == len(stream), f"Placed {idx}, expected {len(stream)}"

    mask_fns = [
        lambda r, c: (r + c) % 2 == 0,
        lambda r, c: r % 2 == 0,
        lambda r, c: c % 3 == 0,
        lambda r, c: (r + c) % 3 == 0,
        lambda r, c: (r // 2 + c // 3) % 2 == 0,
        lambda r, c: (r * c) % 2 + (r * c) % 3 == 0,
        lambda r, c: ((r * c) % 2 + (r * c) % 3) % 2 == 0,
        lambda r, c: ((r + c) % 2 + (r * c) % 3) % 2 == 0,
    ]

    def apply_mask(m):
        g = [row[:] for row in grid]
        fn = mask_fns[m]
        for r in range(N):
            for c in range(N):
                if not is_func[r][c] and fn(r, c):
                    g[r][c] = not g[r][c]
        fb = format_bits(0b00, m)  # EC level M = 00
        # Copy 1
        c1 = [(8,0),(8,1),(8,2),(8,3),(8,4),(8,5),(8,7),(8,8),(7,8),(5,8),(4,8),(3,8),(2,8),(1,8),(0,8)]
        # Copy 2
        c2 = [(N-1,8),(N-2,8),(N-3,8),(N-4,8),(N-5,8),(N-6,8),(N-7,8),
              (8,N-8),(8,N-7),(8,N-6),(8,N-5),(8,N-4),(8,N-3),(8,N-2),(8,N-1)]
        for i in range(15):
            bit = bool((fb >> (14 - i)) & 1)
            g[c1[i][0]][c1[i][1]] = bit
            g[c2[i][0]][c2[i][1]] = bit
        return g

    def penalty(g):
        score = 0
        # Rule 1: 5+ consecutive same color in row/col
        for line in g + [[g[r][c] for r in range(N)] for c in range(N)]:
            run = 1
            for i in range(1, N):
                if line[i] == line[i - 1]:
                    run += 1
                    if run == 5:
                        score += 3
                    elif run > 5:
                        score += 1
                else:
                    run = 1
        # Rule 2: 2x2 blocks
        for r in range(N - 1):
            for c in range(N - 1):
                if g[r][c] == g[r][c+1] == g[r+1][c] == g[r+1][c+1]:
                    score += 3
        # Rule 4: balance
        dark = sum(1 for r in range(N) for c in range(N) if g[r][c])
        pct = abs(dark * 100 // (N * N) - 50)
        score += (pct // 5) * 10
        return score

    best_g = min((apply_mask(m) for m in range(8)), key=penalty)
    return best_g

url = sys.argv[1]
g = make_qr_v3m(url)
N = len(g)
quiet = 4
size = N + 2 * quiet
paths = []
for r in range(N):
    for c in range(N):
        if g[r][c]:
            paths.append(f"M{c+quiet},{r+quiet}h1v1h-1z")
svg = f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {size} {size}" shape-rendering="crispEdges" class="w-56 h-56 rounded-lg bg-white"><rect width="{size}" height="{size}" fill="#ffffff"/><path d="{"".join(paths)}" fill="#000000"/></svg>'
print(svg)
