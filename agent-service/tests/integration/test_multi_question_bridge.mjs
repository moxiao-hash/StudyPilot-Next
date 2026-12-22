import assert from 'node:assert/strict'
import test from 'node:test'

import { registerMultiQuestionBridge } from '../../app/integration/worker_driver.mjs'

function registerBridge(userQuestions) {
  let handler
  registerMultiQuestionBridge({
    on(event, callback) {
      assert.equal(event, 'user-questions/request')
      assert.equal(handler, undefined)
      handler = callback
    },
    get(service) {
      assert.equal(service, 'userQuestions')
      return userQuestions
    },
  })
  assert.equal(typeof handler, 'function')
  return handler
}

const agent = {}
const options = [{ label: '甲', description: '选项甲' }, { label: '乙', description: '选项乙' }]
const questions = [
  { id: 'first', question: ' 选哪一个？ ', header: ' 范围 ', options, multiSelect: false },
  { id: 'second', question: ' 格式：可以选哪些？ ', header: '格式', options, multiSelect: true },
  { id: 'third', question: ' （3/3）何时开始？ ', options, multiSelect: false },
]
const availableService = { ask: () => assert.fail('unexpected ask') }

for (const [label, request, service] of [
  ['one question', { agent, questions: questions.slice(0, 1) }, availableService],
  ['zero questions', { agent, questions: [] }, availableService],
  ['missing questions', { agent }, availableService],
  ['missing agent', { questions }, availableService],
  ['missing request', undefined, availableService],
  ['missing service', { agent, questions }, undefined],
  ['missing ask method', { agent, questions }, {}],
]) {
  test(`delegates to next for ${label}`, async () => {
    const handler = registerBridge(service)
    const nextResult = {}
    let nextCalls = 0
    assert.equal(await handler(request, () => {
      nextCalls += 1
      return nextResult
    }), nextResult)
    assert.equal(nextCalls, 1)
  })
}

test('asks three questions sequentially and returns the answers in order', async () => {
  const signal = new AbortController().signal
  const answers = [
    { id: 'first', labels: ['甲'] },
    { id: 'second', labels: ['甲', '乙'] },
    { id: 'third', labels: ['乙'] },
  ]
  const displayQuestions = ['（1/3）范围：选哪一个？', '（2/3）格式：可以选哪些？', '（3/3）何时开始？']
  let calls = 0
  let completed = 0
  const handler = registerBridge({
    async ask(request) {
      const index = calls++
      assert.equal(index, completed)
      assert.equal(request.agent, agent)
      assert.equal(request.signal, signal)
      assert.equal(request.questions[0].options, options)
      assert.deepEqual(request.questions, [{ ...questions[index], question: displayQuestions[index] }])
      await Promise.resolve()
      completed += 1
      return { answers: [answers[index]] }
    },
  })

  const result = await handler({ agent, questions, signal }, () => assert.fail('unexpected next'))
  assert.equal(calls, 3)
  assert.deepEqual(result, { answers })
})

for (const code of ['ASK_FAILED', 'ASK_ABORTED']) {
  test(`stops after the second question reports ${code}`, async () => {
    const controller = new AbortController()
    const signal = code === 'ASK_ABORTED' ? controller.signal : undefined
    const error = Object.assign(new Error(code), { code })
    const asked = []
    const handler = registerBridge({
      async ask(request) {
        const [question] = request.questions
        asked.push(question.id)
        if (signal) {
          assert.equal(request.signal, signal)
        } else {
          assert.equal(Object.hasOwn(request, 'signal'), false)
        }
        if (question.id === 'first') {
          if (signal) controller.abort()
          return { answers: [{ id: question.id, labels: ['甲'] }] }
        }
        if (signal) assert.equal(request.signal.aborted, true)
        throw error
      },
    })

    await assert.rejects(
      handler({ agent, questions, signal }, () => assert.fail('unexpected next')),
      (actual) => actual === error,
    )
    assert.deepEqual(asked, ['first', 'second'])
  })
}
