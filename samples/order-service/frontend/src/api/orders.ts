const ORDER_API = '/api/orders'

export async function loadOrder(orderId: string) {
  return fetch(`${ORDER_API}/${encodeURIComponent(orderId)}`)
}

export async function createOrder(payload: unknown) {
  return fetch(ORDER_API, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(payload),
  })
}
