"""server.py FOLDER LOG : serves one file the way a bad line does: the first answer breaks off half way, the second is "busy", the rest go on from where they are asked to."""
import http.server, os, sys
folder, log = sys.argv[1], open(sys.argv[2], 'w', buffering=1); seen = [0]
class H(http.server.BaseHTTPRequestHandler):
    def do_GET(s):
        d = open(os.path.join(folder, os.path.basename(s.path)), 'rb').read(); seen[0] += 1; r = s.headers.get('Range'); at = int(r[6:-1]) if r else 0
        print('asked', r, file=log)
        if seen[0] == 2: s.send_error(503); return
        s.send_response(206 if r else 200); s.send_header('Content-Length', str(len(d) - at)); s.end_headers()
        s.wfile.write(d[at:len(d) // 2] if seen[0] == 1 else d[at:])
    def log_message(s, *a): pass
http.server.HTTPServer(('0.0.0.0', 8000), H).serve_forever()
