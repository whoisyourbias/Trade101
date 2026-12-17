import { describe, expect, it } from 'vitest'
import { indicatorDefinitions } from '../chartIndicators'
import { indicatorGuideFooter, indicatorGuides } from '../indicatorGuides'

const banned = ['사세요', '파세요', '매수하세요', '매도하세요', '수익 보장', '반드시 오릅니다', '확실']

describe('지표 설명', () => {
  it('메뉴의 17종 지표마다 요약·읽는 법·주의가 있다', () => {
    const kinds = indicatorDefinitions.map(definition => definition.kind)

    expect(Object.keys(indicatorGuides).sort()).toEqual([...kinds].sort())
    expect(kinds).toHaveLength(17)
    for (const guide of Object.values(indicatorGuides)) {
      expect(guide.summary).not.toBe('')
      expect(guide.howToRead).not.toBe('')
      expect(guide.caution).not.toBe('')
    }
  })

  it.each(Object.entries(indicatorGuides))('%s 설명은 공통 문구를 빼고 200자 이내다', (_, guide) => {
    expect(guide.summary.length + guide.howToRead.length + guide.caution.length).toBeLessThanOrEqual(200)
  })

  it('설명과 공통 문구에 매매 지시나 수익 보장 표현이 없다', () => {
    const texts = [...Object.values(indicatorGuides).flatMap(guide => Object.values(guide)), indicatorGuideFooter]

    for (const text of texts) {
      for (const word of banned) expect(text).not.toContain(word)
    }
  })
})
