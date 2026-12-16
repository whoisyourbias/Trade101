from argparse import ArgumentParser
from datetime import datetime
from pathlib import Path
from time import sleep
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener
from zoneinfo import ZoneInfo
import json

parser = ArgumentParser(description="Bounded read-only Kiwoom mock chart probe")
parser.add_argument('--env-file', type=Path, default=Path('.env'))
parser.add_argument('--ticker', default='005930')
parser.add_argument('--view', choices=('SECOND', 'MINUTE', 'HOUR'), action='append')
parser.add_argument('--second-boundary', help='First retained session open as YYYYMMDDhhmmss')
parser.add_argument('--minute-boundary', help='Oldest retained market date as YYYYMMDD')
parser.add_argument('--hour-boundary', help='Oldest retained market date as YYYYMMDD')
parser.add_argument('--pages', type=int, default=12, choices=range(1, 61), metavar='1..60')
args = parser.parse_args()
views = set(args.view or ('SECOND', 'MINUTE', 'HOUR'))
for view, boundary, pattern in (
    ('SECOND', args.second_boundary, '%Y%m%d%H%M%S'),
    ('MINUTE', args.minute_boundary, '%Y%m%d'),
    ('HOUR', args.hour_boundary, '%Y%m%d'),
):
    if view in views and view != 'SECOND' and not boundary:
        parser.error(f'--{view.lower()}-boundary is required for {view}')
    if boundary:
        datetime.strptime(boundary, pattern)
if not args.ticker.isascii() or not args.ticker.isalnum() or len(args.ticker) != 6:
    parser.error('ticker must be six letters or digits')

config = {}
config_path = args.env_file
for line in config_path.read_text().splitlines():
    key, separated, value = line.partition('=')
    if separated and key.strip() in {'KIWOOM_BASE_URL', 'KIWOOM_APP_KEY', 'KIWOOM_SECRET_KEY'}:
        config[key.strip()] = value.strip().strip('"').strip("'")
endpoint = config['KIWOOM_BASE_URL'].rstrip('/')
if (urlsplit(endpoint).scheme, urlsplit(endpoint).hostname) != ('https', 'mockapi.kiwoom.com'):
    raise SystemExit('Kiwoom mock HTTPS required')

class RejectRedirects(HTTPRedirectHandler):
    def redirect_request(self, request, file_pointer, code, error, headers, new_url):
        return None


http = build_opener(RejectRedirects())

def post(path, body, headers):
    request = Request(endpoint + path, json.dumps(body).encode(), {'Content-Type': 'application/json', **headers})
    with http.open(request, timeout=8) as response:
        return json.load(response), response.headers

try:
    result, _ = post('/oauth2/token', {'grant_type': 'client_credentials', 'appkey': config['KIWOOM_APP_KEY'],
                                       'secretkey': config['KIWOOM_SECRET_KEY']}, {})
except (HTTPError, URLError) as error:
    raise SystemExit(f'Token HTTP/network failure: {getattr(error, "code", type(error).__name__)}') from None
if result.get('return_code') != 0 or not result.get('token'):
    raise SystemExit(f'Token return_code={result.get("return_code")}')
authorization = 'Bearer ' + result['token']
today = datetime.now(ZoneInfo('Asia/Seoul')).strftime('%Y%m%d')
for view, tr, scope, target in [('SECOND','ka11079','1',args.second_boundary),('MINUTE','ka11080','1',args.minute_boundary),
                                ('HOUR','ka11080','60',args.hour_boundary)]:
    if view not in views:
        continue
    headers = {'api-id': tr, 'Authorization': authorization}
    body = {'stk_cd': args.ticker, 'tic_scope': scope, 'upd_stkpc_tp': '1'}
    if view != 'SECOND':
        body['base_dt'] = today
    completed, count = 0, 0
    newest, oldest = None, None
    sessions, seen = set(), set()
    outcome = 'page_budget'
    for _ in range(args.pages):
        sleep(1.1)
        try:
            result, response = post('/api/dostk/chart', body, headers)
        except (HTTPError, URLError) as error:
            outcome = f'HTTP/network {getattr(error, "code", type(error).__name__)}'
            break
        rows = result.get('result_list')
        if result.get('return_code') != 0 or not isinstance(rows, list):
            outcome = f'return_code {result.get("return_code")}'
            break
        dates = [str(row['cntr_tm']) for row in rows]
        completed += 1
        count += len(dates)
        if dates:
            newest = newest or max(dates)
            oldest = min([*dates, *([oldest] if oldest else [])])
            sessions.update(date[:8] for date in dates)
        reached = target and oldest and oldest[:len(target)] <= target
        if reached or (not target and len(sessions) >= 6):
            outcome = 'target_reached'
            break
        cursor, continued = response.get('next-key'), response.get('cont-yn')
        if continued == 'N' and not cursor:
            outcome = 'confirmed_end'
            break
        if continued != 'Y' or not cursor or cursor in seen:
            outcome = 'invalid_continuation'
            break
        seen.add(cursor)
        headers.update({'cont-yn': 'Y', 'next-key': cursor})
    print(json.dumps(dict(view=view, pages=completed, rows=count, newest=newest, oldest=oldest,
                          ticker=args.ticker, sessions=len(sessions), outcome=outcome, date=today)), flush=True)
