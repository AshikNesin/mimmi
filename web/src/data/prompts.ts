import list from '../../../spec/prompts.json'

export const prompts: string[] = list

function dayOfYear(d: Date): number {
  const start = new Date(d.getFullYear(), 0, 0)
  return Math.round((new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime() - start.getTime()) / 86400000)
}

/** Prompt of the day: prompts[dayOfYear mod count], the same on the phone (spec/README.md). */
export function promptOfDay(d: Date, offset = 0): string {
  const n = prompts.length
  return prompts[(((dayOfYear(d) + offset) % n) + n) % n]
}

export function draftFromPrompt(p: string): string {
  return `> ${p}\n\n`
}
