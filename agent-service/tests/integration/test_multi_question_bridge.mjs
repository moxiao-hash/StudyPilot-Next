import assert from 'node:assert/strict'
import test from 'node:test'

import {
  enrichQuestionEvent,
  installQuestionCustomInputSupport,
  registerMultiQuestionBridge,
} from '../../app/integration/worker_driver.mjs'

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

const opaqueQuestionId = /^[A-Za-z0-9][A-Za-z0-9_.:-]{7,127}$/

for (const fails of [false, true]) {
  test(`enriches a single option question and clears stored options after ${fails ? 'failure' : 'success'}`, async () => {
    const store = new Map()
    const question = { ...questions[0], id: 'q1' }
    const request = { agent, questions: [question] }
    const error = new Error('ask failed')
    const userQuestions = {
      async ask(forwarded) {
        assert.equal(this, userQuestions)
        const [q] = forwarded.questions
        assert.match(q.id, opaqueQuestionId)
        assert.deepEqual(forwarded, { agent, questions: [{ ...question, id: q.id, options: undefined }] })
        assert.equal(store.get(q.id), options)

        const eventQuestion = Object.freeze({ questionId: q.id, text: q.question, options: [] })
        const event = Object.freeze({
          type: 'INTERACTION_REQUIRED',
          payload: Object.freeze({ interactionId: 'interaction-1', question: eventQuestion }),
        })
        const enriched = enrichQuestionEvent(event, store)
        assert.notEqual(enriched, event)
        assert.deepEqual(enriched, {
          ...event,
          payload: { ...event.payload, question: { ...eventQuestion, options } },
        })
        assert.deepEqual(event.payload.question.options, [])
        assert.equal(enrichQuestionEvent(event, new Map()), event)

        if (fails) throw error
        return { answers: [{ id: q.id, labels: ['自定义回答'] }] }
      },
    }
    const ctx = { get: () => userQuestions }
    installQuestionCustomInputSupport(ctx, store)
    const wrappedAsk = userQuestions.ask
    installQuestionCustomInputSupport(ctx, store)
    assert.equal(userQuestions.ask, wrappedAsk)

    if (fails) {
      await assert.rejects(userQuestions.ask(request), actual => actual === error)
    } else {
      assert.deepEqual(await userQuestions.ask(request), { answers: [{ id: 'q1', labels: ['自定义回答'] }] })
    }
    assert.equal(store.size, 0)
    assert.equal(question.options, options)
  })
}

test('passes through questions with an intent', async () => {
  const store = new Map()
  const request = { agent, questions: [{ ...questions[0], intent: 'confirm' }] }
  const result = { answers: [] }
  const userQuestions = {
    async ask(forwarded) {
      assert.equal(forwarded, request)
      assert.equal(forwarded.questions[0].options, options)
      assert.equal(store.size, 0)
      return result
    },
  }
  installQuestionCustomInputSupport({ get: () => userQuestions }, store)
  assert.equal(await userQuestions.ask(request), result)
})

test('allows custom input for each option question in the multi-question bridge', async () => {
  const store = new Map()
  const optionQuestions = questions.slice(0, 2)
  const ids = []
  const userQuestions = {
    async ask({ questions: [question] }) {
      assert.match(question.id, opaqueQuestionId)
      assert.equal(question.options, undefined)
      assert.equal(store.get(question.id), options)
      assert.equal(store.size, 1)
      ids.push(question.id)
      return { answers: [{ id: question.id, labels: ['自定义回答'] }] }
    },
  }
  const handler = registerBridge(userQuestions)
  installQuestionCustomInputSupport({ get: () => userQuestions }, store)

  assert.deepEqual(await handler({ agent, questions: optionQuestions }, () => assert.fail('unexpected next')), {
    answers: optionQuestions.map(({ id }) => ({ id, labels: ['自定义回答'] })),
  })
  assert.equal(new Set(ids).size, optionQuestions.length)
  assert.equal(store.size, 0)
})
