"""문항 전용 예시 행만 바꾼다. 실시간 계좌와 주문 이력은 바꾸지 않는다."""

from datetime import date, time
from math import isfinite

from run import require


def validate_rows(raw, rows):
    material = raw.get('material', {})
    require(material.get('source') == 'EXAMPLE', '예시 자료만 변경할 수 있습니다.')
    original = material['data']['rows']
    require(isinstance(rows, list) and len(rows) == len(original), '자료 행 개수')
    kind = material['kind']
    for row, base in zip(rows, original, strict=True):
        require(isinstance(row, dict) and row.keys() == base.keys(), '자료 열')
        for field, value in row.items():
            if field in ('id', 'period', 'symbol', 'side', 'orderType', 'priority'):
                require(type(value) is type(base[field]) and value == base[field], field)
            elif field == 'date':
                require(date.fromisoformat(value).isoformat() == value, field)
            elif field == 'time':
                require(time.fromisoformat(value).isoformat(timespec='minutes') == value, field)
            elif field == 'isBusinessDay':
                require(type(value) is bool, field)
            elif field == 'label':
                require(isinstance(value, str) and 0 < len(value.strip()) <= 100, field)
            else:
                decimal = field in ('changeRate', 'weight', 'movingAverage')
                require(type(value) is int or (decimal and type(value) is float), field)
                require(isfinite(value) and abs(value) <= 2**53 - 1, field)
                if field in (
                    'price',
                    'previousClose',
                    'limitPrice',
                    'ordered',
                    'baseAmount',
                    'open',
                    'close',
                    'low',
                    'high',
                    'movingAverage',
                ):
                    require(value > 0, field)
                elif field not in ('grossProfit', 'netProfit', 'changeRate'):
                    require(value >= 0, field)
                if field in (
                    'ordered',
                    'filled',
                    'remaining',
                    'quantity',
                    'reservedQuantity',
                    'availableQuantity',
                ):
                    require(value <= 2147483647, field)
        if kind == 'CANDLE':
            require(
                row['low'] <= min(row['open'], row['close']) <= max(row['open'], row['close']) <= row['high'],
                kind,
            )
        elif kind == 'QUOTE':
            require(abs((row['price'] / row['previousClose'] - 1) * 100 - row['changeRate']) <= 0.00501, kind)
        elif kind == 'STATEMENT':
            require(row['grossProfit'] - row['fee'] - row['tax'] == row['netProfit'], kind)
        elif kind == 'BALANCE':
            require(row['cash'] - row['reservedCash'] == row['availableCash'], kind)
            require(row['quantity'] - row['reservedQuantity'] == row['availableQuantity'], kind)
        elif kind == 'ORDER_HISTORY':
            require(row['ordered'] >= row['filled'] + row['remaining'], kind)
        elif kind in ('ORDER_BOOK', 'ORDER_CONFIRM'):
            require(row['quantity'] > 0, kind)
        elif kind == 'ASSET_GRAPH':
            require(
                row['weight'] <= 100
                and abs(row['amount'] / row['baseAmount'] * 100 - row['weight']) <= 0.00501,
                kind,
            )
    if kind in ('CALENDAR', 'CANDLE', 'WITHDRAWAL'):
        dates = [r['date'] for r in rows]
        require(dates == sorted(set(dates)), '날짜 순서')
