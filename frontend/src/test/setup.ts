import '@testing-library/jest-dom/vitest'
import { afterEach } from 'vitest'
import { cleanup } from '@testing-library/react'

// vitest runs without globals, so RTL cannot auto-register cleanup; without
// this, DOM from previous tests leaks and label/text queries match duplicates.
afterEach(() => cleanup())
