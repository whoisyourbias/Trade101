/** 튜터 API 타입. 서버 `domain/tutor/dto`의 필드 이름을 그대로 쓴다. */

export type LearningArea = 'BASIC' | 'ORDER' | 'SETTLEMENT' | 'PORTFOLIO' | 'CHART'
export const learningAreas: readonly LearningArea[] = ['BASIC', 'ORDER', 'SETTLEMENT', 'PORTFOLIO', 'CHART']
export const learningAreaLabels: Record<LearningArea, string> = {
  BASIC: '기본 용어',
  ORDER: '주문 방식과 체결 규칙',
  SETTLEMENT: '체결 후 현금과 결제',
  PORTFOLIO: '계좌와 포트폴리오 읽기',
  CHART: '차트 읽기',
}

export type StepType = 'INFO' | 'ACTION' | 'ANSWER'
export type ActionType = 'BUY' | 'SELL' | 'HOLD'
export type OrderType = 'MARKET' | 'LIMIT'
export type StepResult = 'CORRECT' | 'INCORRECT' | 'EXHAUSTED' | 'REJECTED'
export type AnswerType = 'SELECT' | 'CHOICE' | 'NUMBER'
export type MaterialKind =
  | 'QUOTE' | 'ORDER_BOOK' | 'ORDER_HISTORY' | 'ORDER_CONFIRM' | 'BALANCE'
  | 'STATEMENT' | 'CALENDAR' | 'WITHDRAWAL' | 'ASSET_GRAPH' | 'CANDLE'
export type MaterialSource = 'EXAMPLE' | 'PORTFOLIO'
export type MasteryStatus = 'NOT_STARTED' | 'IN_PROGRESS' | 'MASTERED'

export interface ScenarioStock {
  symbol: string
  name: string
  /** 배열 인덱스가 tick이다. */
  prices: number[]
}

export interface Scenario {
  initialCash: number
  stocks: ScenarioStock[]
}

/** 자료 한 행. `id` 외의 필드는 자료 종류마다 다르다. */
export type MaterialRow = { id: string } & Record<string, string | number | boolean | null>

export interface Material {
  kind: MaterialKind
  source: MaterialSource
  data: { rows?: MaterialRow[]; symbol?: string }
}

export interface AnswerTarget {
  id: string
  rowId: string
  field: string
  label: string
}

export interface AnswerChoice {
  id: string
  text: string
}

export interface AnswerSpec {
  type: AnswerType
  targets?: AnswerTarget[]
  choices?: AnswerChoice[]
  unit?: string
}

export interface TutorialStep {
  id: string
  type: StepType
  tick: number
  concept: string
  instruction: string
  allowedActions?: ActionType[] | null
  guided?: boolean | null
  material?: Material | null
  answerSpec?: AnswerSpec | null
}

export interface TutorialDetail {
  id: string
  title: string
  area: LearningArea
  scenario: Scenario
  steps: TutorialStep[]
}

export type Answer =
  | { type: 'SELECT'; targetId: string }
  | { type: 'CHOICE'; choiceId: string }
  | { type: 'NUMBER'; value: number; unit: string }

export interface OrderAction {
  stepId: string
  action: ActionType
  symbol?: string
  orderType?: OrderType
  quantity?: number
  limitPrice?: number
}

export interface AnswerAction {
  stepId: string
  answer: Answer
}

/** 주문·관망 또는 답변 중 하나만 갖는다. */
export type TutorAction = OrderAction | AnswerAction

export function isAnswerAction(action: TutorAction): action is AnswerAction {
  return 'answer' in action
}

export interface Holding {
  symbol: string
  quantity: number
  reservedQuantity: number
  purchaseAmount: number
  averagePrice: number
  marketValue: number
  unrealizedPnl: number
  returnRate: number
  /** 현금을 제외한 보유 주식 평가금액 대비 비중(%) */
  weight: number
}

export interface PendingOrder {
  symbol: string
  action: ActionType
  quantity: number
  limitPrice: number
}

export interface Portfolio {
  tick: number
  /** 예약 현금을 포함한 보유 현금 */
  cash: number
  reservedCash: number
  holdings: Holding[]
  pendingOrders: PendingOrder[]
  totalPurchaseAmount: number
  totalMarketValue: number
  totalUnrealizedPnl: number
  totalReturnRate: number
  realizedPnl: number
  totalAssets: number
}

export interface StepPortfolio {
  stepId: string
  portfolio: Portfolio
}

export interface AppliedAction {
  stepId: string
  action: ActionType
  symbol: string | null
  orderType: OrderType | null
  quantity: number | null
  limitPrice: number | null
}

export interface CheckpointResult {
  stepId: string
  attempt: number
  result: StepResult
  feedback: string
  canRetry: boolean
  portfolio: Portfolio
  appliedSolution?: AppliedAction | null
  revealedAnswer?: Answer | null
}

export interface QuizQuestion {
  id: string
  concept: string
  question: string
  choices: AnswerChoice[]
}

export interface Quiz {
  passScore: number
  questions: QuizQuestion[]
}

export interface CompletionResult {
  completionId: number
  firstTryCorrectCount: number
  exhaustedCount: number
  completedAt: string
  quiz: Quiz
}

export interface QuizAnswer {
  questionId: string
  choiceId: string
}

export interface QuizQuestionResult {
  questionId: string
  choiceId: string
  correct: boolean
  answerId: string
  explanation: string
}

export interface QuizAttemptResult {
  attemptId: number
  score: number
  questionCount: number
  passed: boolean
  results: QuizQuestionResult[]
  finalFeedback: {
    message: string
    reviewConcepts: { id: string; name: string }[]
    source: string
  }
}

/** #165 연동 계약안의 튜터 홈. 완료 이력이 한 건 이상이면 COMPLETED다. */
export type TutorialStatus = 'COMPLETED' | 'INCOMPLETE'

export interface TutorHomeTutorial {
  id: string
  order: number
  title: string
  description: string
  concepts: { id: string; name: string }[]
  /** 분 단위 */
  estimatedMinutes: number
  status: TutorialStatus
}

export interface TutorHome {
  areas: { area: LearningArea; tutorials: TutorHomeTutorial[] }[]
}

/** #172 평가 결과 형식 */
export interface Ratio {
  numerator: number
  denominator: number
  percent: number
}

export type EvaluationReason =
  | 'NO_EVALUATION_ITEMS' | 'NOT_STARTED' | 'ALL_CONDITIONS_MET' | 'PROGRESS_INCOMPLETE'
  | 'FINAL_ACCURACY_NOT_PERFECT' | 'INSUFFICIENT_INDEPENDENT_ITEMS' | 'NO_CORRECT_QUIZ'

export interface ConceptEvaluation {
  conceptId: string
  area: LearningArea
  progress: Ratio | null
  finalAccuracy: Ratio | null
  status: MasteryStatus
  reasons: EvaluationReason[]
  judgedIndependentItemCount: number
  correctQuizCount: number
  firstTryAccuracy: Ratio | null
  retrySuccessRate: Ratio | null
}

export interface LearningEvaluation {
  overallProgressPercent: number | null
  overallFirstTryAccuracy: Ratio | null
  overallRetrySuccessRate: Ratio | null
  areas: { area: LearningArea; progressPercent: number | null; conceptIds: string[] }[]
  concepts: ConceptEvaluation[]
}

/** 임시 계약 (#167 확정 전) */
export interface LearningReport {
  generatedAt: string
  evaluation: LearningEvaluation
  conceptNames: Record<string, string>
  sections: { key: string; title: string; body: string }[]
}
