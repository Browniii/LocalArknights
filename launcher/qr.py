"""A small QR code maker (byte mode, level M, versions 1-10), so an invite link never leaves this PC."""

# version: (error correction bytes per block, data bytes of each block)
BLOCKS = {1: (10, [16]), 2: (16, [28]), 3: (26, [44]), 4: (18, [32] * 2), 5: (24, [43] * 2), 6: (16, [27] * 4),
          7: (18, [31] * 4), 8: (22, [38, 38, 39, 39]), 9: (22, [36, 36, 36, 37, 37]), 10: (26, [43] * 4 + [44])}
ALIGN = {1: [], 2: [6, 18], 3: [6, 22], 4: [6, 26], 5: [6, 30], 6: [6, 34], 7: [6, 22, 38], 8: [6, 24, 42],
         9: [6, 26, 46], 10: [6, 28, 50]}
MASKS = [lambda x, y: (x + y) % 2 == 0, lambda x, y: y % 2 == 0, lambda x, y: x % 3 == 0, lambda x, y: (x + y) % 3 == 0,
         lambda x, y: (x // 3 + y // 2) % 2 == 0, lambda x, y: x * y % 2 + x * y % 3 == 0,
         lambda x, y: (x * y % 2 + x * y % 3) % 2 == 0, lambda x, y: ((x + y) % 2 + x * y % 3) % 2 == 0]


def _mul(a, b):
    r = 0
    for i in range(7, -1, -1):
        r = (r << 1) ^ ((r >> 7) * 0x11D)
        r ^= ((b >> i) & 1) * a
    return r


def _correction(data, n):
    gen = [0] * (n - 1) + [1]
    root = 1
    for _ in range(n):
        for j in range(n):
            gen[j] = _mul(gen[j], root)
            if j + 1 < n:
                gen[j] ^= gen[j + 1]
        root = _mul(root, 2)
    rest = [0] * n
    for byte in data:
        factor = byte ^ rest.pop(0)
        rest.append(0)
        rest = [r ^ _mul(g, factor) for r, g in zip(rest, gen)]
    return rest


def _codewords(data):
    for version, (ec, sizes) in BLOCKS.items():
        count_bits = 8 if version < 10 else 16
        room = sum(sizes) * 8
        if 4 + count_bits + 8 * len(data) <= room:
            break
    else:
        raise ValueError("text is too long for a QR code")
    bits = "0100" + format(len(data), f"0{count_bits}b") + "".join(format(b, "08b") for b in data)
    bits += "0" * min(4, room - len(bits))
    bits += "0" * (-len(bits) % 8)
    words = [int(bits[i:i + 8], 2) for i in range(0, len(bits), 8)]
    words += [(0xEC, 0x11)[i % 2] for i in range(sum(sizes) - len(words))]
    blocks, at = [], 0
    for size in sizes:
        blocks.append(words[at:at + size])
        at += size
    checks = [_correction(b, ec) for b in blocks]
    out = [b[i] for i in range(max(sizes)) for b in blocks if i < len(b)]
    out += [c[i] for i in range(ec) for c in checks]
    return version, out


def _bch(value, poly, shift):
    rest = value << shift
    while rest.bit_length() >= poly.bit_length():
        rest ^= poly << (rest.bit_length() - poly.bit_length())
    return (value << shift) | rest


def _penalty(m):
    size, score = len(m), 0
    for lines in (m, list(zip(*m))):
        for line in lines:
            run = 1
            for i in range(1, size + 1):
                if i < size and line[i] == line[i - 1]:
                    run += 1
                    continue
                if run >= 5:
                    score += run - 2
                run = 1
            text = "".join("1" if v else "0" for v in line)
            for pattern in ("10111010000", "00001011101"):
                score += 40 * sum(text.startswith(pattern, i) for i in range(size - 10))
    for y in range(size - 1):
        for x in range(size - 1):
            if m[y][x] == m[y][x + 1] == m[y + 1][x] == m[y + 1][x + 1]:
                score += 3
    dark = sum(map(sum, m)) * 100 // (size * size)
    return score + abs(dark - 50) // 5 * 10


def matrix(text):
    """The code as rows of "1" (dark) and "0" (light), without the white border."""
    version, words = _codewords(text.encode("utf-8"))
    size = 17 + 4 * version
    grid = [[False] * size for _ in range(size)]
    fixed = [[False] * size for _ in range(size)]

    def put(row, col, dark):
        if 0 <= row < size and 0 <= col < size:
            grid[row][col] = bool(dark)
            fixed[row][col] = True

    for i in range(size):
        put(6, i, i % 2 == 0)
        put(i, 6, i % 2 == 0)
    for cy, cx in ((3, 3), (3, size - 4), (size - 4, 3)):
        for dy in range(-4, 5):
            for dx in range(-4, 5):
                put(cy + dy, cx + dx, max(abs(dx), abs(dy)) not in (2, 4))
    places = ALIGN[version]
    last = len(places) - 1
    for i, cy in enumerate(places):
        for j, cx in enumerate(places):
            if (i, j) in ((0, 0), (0, last), (last, 0)):
                continue
            for dy in range(-2, 3):
                for dx in range(-2, 3):
                    put(cy + dy, cx + dx, max(abs(dx), abs(dy)) != 1)

    def format_bits(mask):
        bits = _bch(mask, 0x537, 10) ^ 0x5412          # level M is 00, so only the mask number is left
        bit = lambda i: (bits >> i) & 1
        for i in range(6):
            put(i, 8, bit(i))
        put(7, 8, bit(6))
        put(8, 8, bit(7))
        put(8, 7, bit(8))
        for i in range(9, 15):
            put(8, 14 - i, bit(i))
        for i in range(8):
            put(8, size - 1 - i, bit(i))
        for i in range(8, 15):
            put(size - 15 + i, 8, bit(i))
        put(size - 8, 8, True)

    format_bits(0)
    if version >= 7:
        bits = _bch(version, 0x1F25, 12)
        for i in range(18):
            a, b = size - 11 + i % 3, i // 3
            put(b, a, (bits >> i) & 1)
            put(a, b, (bits >> i) & 1)

    stream = "".join(format(w, "08b") for w in words)
    at, right = 0, size - 1
    while right >= 1:
        if right == 6:
            right = 5
        for step in range(size):
            for x in (right, right - 1):
                y = size - 1 - step if (right + 1) & 2 == 0 else step
                if not fixed[y][x] and at < len(stream):
                    grid[y][x] = stream[at] == "1"
                    at += 1
        right -= 2

    best = None
    for number, rule in enumerate(MASKS):
        format_bits(number)
        tried = [[grid[y][x] != (not fixed[y][x] and rule(x, y)) for x in range(size)] for y in range(size)]
        score = _penalty(tried)
        if best is None or score < best[0]:
            best = score, tried
    return ["".join("1" if v else "0" for v in row) for row in best[1]]
