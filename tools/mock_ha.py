"""A pretend Home Assistant with made-up readings, to try the TV app without a real one:
    python3 tools/mock_ha.py            then enter http://<this computer's address>:8123 in setup.html
Every sign-in succeeds, so run it only at home and only while testing.
POST /set?garage=open&person=not_home&co2=1200&fail=503 changes what it says."""
import json, datetime, urllib.parse as u
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
now = lambda m=0: (datetime.datetime.now(datetime.timezone.utc) - datetime.timedelta(minutes=m)).isoformat()
S = dict(garage='closed', person='home', co2='640', music='playing', light='on', fail='')
KEY = 'pretend-access'
def states():
    e = lambda i, s, **a: dict(entity_id=i, state=s, attributes=a, last_changed=now(5), last_updated=now(5))
    return [e('climate.hallway', 'heat', current_temperature=71, current_humidity=44, temperature=70, hvac_action='idle', friendly_name='Hallway'),
            e('sensor.living_room_co2', S['co2'], device_class='carbon_dioxide', unit_of_measurement='ppm'),
            e('sensor.living_room_voc', '210', device_class='volatile_organic_compounds', unit_of_measurement='\u00b5g/m\u00b3'),
            e('light.kitchen', S['light']), e('light.bedroom', 'off'), e('light.all', 'on', entity_id=['light.kitchen', 'light.bedroom']),
            e('cover.garage_door', S['garage'], device_class='garage'), e('cover.blind', 'open', device_class='blind'),
            e('person.alex', S['person'], friendly_name='Alex'),
            e('sensor.front_door_last_activity', now(42), device_class='timestamp'),
            e('media_player.kitchen', S['music'], media_title='Sample Song', media_artist='Sample Artist'),
            e('lock.front', 'locked', friendly_name='Front door'), e('binary_sensor.leak', 'off', device_class='moisture', friendly_name='Sink')]
class H(BaseHTTPRequestHandler):
    def out(self, code, body=b'', **h):
        if not isinstance(body, bytes): body = json.dumps(body).encode()
        self.send_response(code)
        for k, v in h.items(): self.send_header(k, v)
        self.send_header('Content-Length', str(len(body))); self.end_headers(); self.wfile.write(body)
    def do_GET(self):
        p = u.urlparse(self.path); q = dict(u.parse_qsl(p.query))
        if p.path == '/auth/authorize':
            return self.out(302, Location=q['redirect_uri'] + '?' + u.urlencode(dict(code='pretend', state=q['state'])))
        if S['fail']: return self.out(int(S['fail']))
        if self.headers.get('Authorization') != 'Bearer ' + KEY: return self.out(401)
        if p.path == '/api/states': return self.out(200, states())
        if p.path.startswith('/api/history/period/'):
            return self.out(200, [[dict(state=str(600 + 25 * (i % 9)), last_changed=now(1440 - 15 * i)) for i in range(96)]])
        if p.path == '/api/calendars': return self.out(200, [dict(entity_id='calendar.family', name='Family')])
        if p.path.startswith('/api/calendars/'):
            t = datetime.datetime.now().astimezone().replace(hour=18, minute=30, second=0, microsecond=0)
            return self.out(200, [dict(summary='Dinner with friends', start=dict(dateTime=t.isoformat()), end=dict(dateTime=(t + datetime.timedelta(hours=2)).isoformat()))])
        self.out(404)
    def do_POST(self):
        p = u.urlparse(self.path); body = self.rfile.read(int(self.headers.get('Content-Length') or 0)).decode()
        if p.path == '/set':
            S.update(dict(u.parse_qsl(p.query, keep_blank_values=True))); return self.out(200, S)
        if p.path == '/auth/token':
            f = dict(u.parse_qsl(body))
            if f.get('grant_type') == 'authorization_code' and f.get('code') != 'pretend': return self.out(400)
            return self.out(200, dict(access_token=KEY, refresh_token='pretend-refresh', expires_in=1800, token_type='Bearer'))
        self.out(404)
if __name__ == '__main__': ThreadingHTTPServer(('0.0.0.0', 8123), H).serve_forever()
