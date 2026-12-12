import io, re, sys

p = 'app/src/main/java/com/himusic/player/MainActivity.kt'
src = io.open(p, encoding='utf-8').read().split('\n')

start = None
end = None
for i, line in enumerate(src):
    if 'private val BRIDGE_JS = """' in line:
        start = i
    if start is not None and i > start and line.strip() == '""".trimIndent()':
        end = i
        break

if start is None or end is None:
    sys.exit('could not locate BRIDGE_JS block')

new_js = io.open('bridge_new.js', encoding='utf-8').read().rstrip('\n').split('\n')
out = src[:start] + new_js + src[end + 1:]
io.open(p, 'w', encoding='utf-8').write('\n'.join(out))
print('replaced lines %d..%d, new total %d' % (start + 1, end + 1, len(out)))
