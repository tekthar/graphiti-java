# Copyright 2026, graphiti-java contributors
# Licensed under the Apache License, Version 2.0. See LICENSE.
"""Generates the Unicode 15 override tables for graphiti-java's Unicode15 class.

Inputs: two dumps made by Dump.java, one on JDK 11 (Unicode 10.0) and one on JDK 21 (Unicode 15.0). Columns:
code point, general category, full lower, full upper, simple lower, simple upper, Character flags, regex flags
(\\p{L}, \\p{N}, (?U)\\w, (?U)\\s), isUpperCase and isLowerCase. Output: the template with its data placeholders filled
in. The script asserts the assumptions the Java class relies on (one-to-one case mappings for changed code points,
letters, numbers and cased characters only ever added, never removed).

usage: python3 gen.py d11.tsv d21.tsv Unicode15.template.java Unicode15.java
"""
import sys

old_path, new_path, template_path, out_path = sys.argv[1:5]
old = [line.rstrip('\n').split('\t') for line in open(old_path, encoding='utf-8')]
new = [line.rstrip('\n').split('\t') for line in open(new_path, encoding='utf-8')]
assert len(old) == len(new) == 0x110000

type_ranges = []
for cp, (x, y) in enumerate(zip(old, new)):
    if x[1] != y[1]:
        t = int(y[1])
        if type_ranges and type_ranges[-1][1] == cp - 1 and type_ranges[-1][2] == t:
            type_ranges[-1][1] = cp
        else:
            type_ranges.append([cp, cp, t])

case = []
for cp, (x, y) in enumerate(zip(old, new)):
    if x[2:6] != y[2:6]:
        full_lower = y[2].split()
        full_upper = y[3].split()
        # The class maps these one code point to one; a multi-code-point mapping would need a different table.
        assert len(full_lower) == 1 and len(full_upper) == 1, hex(cp)
        assert int(full_lower[0], 16) == int(y[4], 16) and int(full_upper[0], 16) == int(y[5], 16), hex(cp)
        case.append((cp, int(y[4], 16), int(y[5], 16)))

additions = []
for cp, (x, y) in enumerate(zip(old, new)):
    was = x[7][0] == '1' or x[7][1] == '1'
    now = y[7][0] == '1' or y[7][1] == '1'
    assert not (was and not now), 'a letter or number stopped being one: %X' % cp
    if now and not was:
        if additions and additions[-1][1] == cp - 1:
            additions[-1][1] = cp
        else:
            additions.append([cp, cp])


def added_ranges(flag_index):
    ranges = []
    for cp, (x, y) in enumerate(zip(old, new)):
        was, now = x[8][flag_index] == '1', y[8][flag_index] == '1'
        assert not (was and not now), 'a code point lost a case property: %X' % cp
        if now and not was:
            if ranges and ranges[-1][1] == cp - 1:
                ranges[-1][1] = cp
            else:
                ranges.append([cp, cp])
    return ranges


upper_additions = added_ranges(0)
lower_additions = added_ranges(1)


def rows(items, per_line):
    lines = []
    for i in range(0, len(items), per_line):
        lines.append('            ' + ', '.join(items[i:i + per_line]) + ',')
    return '\n'.join(lines)


type_block = rows(['0x%X, 0x%X, %d' % tuple(r) for r in type_ranges], 4)
case_block = rows(['0x%X, 0x%X, 0x%X' % c for c in case], 4)
regex_block = ''.join(('\\\\x{%X}' % s) if s == e else ('\\\\x{%X}-\\\\x{%X}' % (s, e)) for s, e in additions)

text = open(template_path, encoding='utf-8').read()
text = text.replace('/*TYPE_RANGES*/', type_block).replace('/*CASE*/', case_block).replace('/*ADDITIONS*/', regex_block)
text = text.replace('/*UPPER*/', rows(['0x%X, 0x%X' % tuple(r) for r in upper_additions], 6))
text = text.replace('/*LOWER*/', rows(['0x%X, 0x%X' % tuple(r) for r in lower_additions], 6))
open(out_path, 'w', encoding='utf-8').write(text)
print('%d type ranges, %d case overrides, %d letter/number addition ranges, %d uppercase and %d lowercase ranges'
      % (len(type_ranges), len(case), len(additions), len(upper_additions), len(lower_additions)))
