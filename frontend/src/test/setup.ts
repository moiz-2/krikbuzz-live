import '@testing-library/jest-dom/vitest';

function createMemoryStorage(): Storage {
  const store = new Map<string, string>();
  return {
    get length() {
      return store.size;
    },
    clear() {
      store.clear();
    },
    getItem(key: string) {
      return store.has(key) ? (store.get(key) ?? null) : null;
    },
    key(index: number) {
      return Array.from(store.keys())[index] ?? null;
    },
    removeItem(key: string) {
      store.delete(key);
    },
    setItem(key: string, value: string) {
      store.set(key, String(value));
    },
  };
}

// Node 26 exposes an unbacked localStorage global unless --localstorage-file is passed.
if (typeof window !== 'undefined') {
  let hasWorkingStorage = false;
  try {
    hasWorkingStorage = typeof window.localStorage?.getItem === 'function';
  } catch {
    hasWorkingStorage = false;
  }
  if (!hasWorkingStorage) {
    const memoryStorage = createMemoryStorage();
    Object.defineProperty(window, 'localStorage', {
      configurable: true,
      value: memoryStorage,
    });
    Object.defineProperty(globalThis, 'localStorage', {
      configurable: true,
      value: memoryStorage,
    });
  }
}
