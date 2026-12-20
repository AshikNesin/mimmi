import { describe, expect, it } from 'vitest'
import { normalizeTag } from './model'

describe('normalizeTag', () => {
  it('lowercases and drops the leading #', () => {
    expect(normalizeTag(' #Morning ')).toBe('morning')
    expect(normalizeTag('##x')).toBe('x')
  })
  it('never keeps a comma: typing "walks," is the tag "walks"', () => {
    expect(normalizeTag('walks,')).toBe('walks')
    expect(normalizeTag(',')).toBe('')
  })
  it('joins the words of a Day One tag with hyphens', () => {
    expect(normalizeTag('Hill  Station')).toBe('hill-station')
  })
})
