const STOCK_CODE = /^[0-9A-Z]{6}$/

export function isStockCode(code: string | null): code is string {
  return code !== null && STOCK_CODE.test(code)
}
