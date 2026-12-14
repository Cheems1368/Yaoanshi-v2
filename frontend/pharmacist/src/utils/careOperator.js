export function careOperatorText(actor, fallback = '本人') {
  if (!actor) return fallback
  const name = actor.name || (actor.operatorType === 'FAMILY' ? '家属' : '本人')
  return `${actor.operatorType === 'FAMILY' ? '亲情号 · ' : ''}${name}${actor.relationship ? `（${actor.relationship}）` : ''}`
}
