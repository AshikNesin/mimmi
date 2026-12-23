// libjxl in its own thread, so packing a photo never freezes the page.
import { run, type Op } from './codec'
import createModule from './mimmi_jxl.js'

export interface Request {
  id: number
  op: Op
  data: ArrayBuffer
  maxPixels: number
}

export interface Reply {
  id: number
  data: ArrayBuffer | null
}

const scope = self as unknown as { onmessage: (e: MessageEvent<Request>) => void; postMessage(m: Reply, transfer: Transferable[]): void }
const ready = createModule()

scope.onmessage = async ({ data: { id, op, data, maxPixels } }) => {
  try {
    const out = run(await ready, op, data, maxPixels)
    scope.postMessage({ id, data: out }, out ? [out] : [])
  } catch (e) {
    scope.postMessage({ id, data: null }, [])
    // An aborted module cannot be used again. A rejected promise stays inside the worker; a thrown error reaches
    // the page's onerror, which replaces it.
    setTimeout(() => {
      throw e
    })
  }
}
