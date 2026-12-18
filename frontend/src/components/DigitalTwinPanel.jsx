import React, { useState, useEffect, useCallback } from 'react'
import { Line, Bar } from 'react-chartjs-2'
import { Cpu, Sliders, Save, Trash2, Sparkles, AlertTriangle, CheckCircle2, Target } from 'lucide-react'
import { useTranslation } from 'react-i18next'
import api from '../api/axios'
import { useAuth } from '../context/AuthContext'
import { formatCurrency, getCurrencySymbol, toUsd, convertUsd } from '../utils/currency'
import { CHART_THEME } from '../utils/chartSetup'

const SLIDER_CATEGORIES = [
  { key: 'Food & Dining', label: 'Food & Dining' },
  { key: 'Transportation', label: 'Travel & Transport' },
  { key: 'Shopping & Tech', label: 'Shopping & Tech' },
  { key: 'Entertainment', label: 'Entertainment' },
  { key: 'Utilities & Bills', label: 'Rent & Utilities' },
]

function DigitalTwinPanel({ goals = [] }) {
  const { i18n } = useTranslation()
  const { user } = useAuth()
  const currency = user?.preferredCurrency || 'USD'
  const symbol = getCurrencySymbol(currency)

  const [twin, setTwin] = useState(null)
  const [simResult, setSimResult] = useState(null)
  const [savedScenarios, setSavedScenarios] = useState([])
  const [comparison, setComparison] = useState(null)
  const [loading, setLoading] = useState(true)
  const [simLoading, setSimLoading] = useState(false)
  const [errorMsg, setErrorMsg] = useState('')

  // What-If controls (in user's preferred currency for absolute inputs)
  const [incomeDeltaUser, setIncomeDeltaUser] = useState(0)
  const [rentDeltaUser, setRentDeltaUser] = useState(0)
  const [extraSavingsUser, setExtraSavingsUser] = useState(0)
  const [oneOffAmountUser, setOneOffAmountUser] = useState(0)
  const [oneOffMonth, setOneOffMonth] = useState(1)
  const [horizonMonths, setHorizonMonths] = useState(12)
  const [pctAdj, setPctAdj] = useState({
    'Food & Dining': 0,
    'Transportation': 0,
    'Shopping & Tech': 0,
    'Entertainment': 0,
    'Utilities & Bills': 0,
  })
  const [stoppedSubIds, setStoppedSubIds] = useState([])
  const [scenarioName, setScenarioName] = useState('')
  const [savingScenario, setSavingScenario] = useState(false)

  // Counterfactual Goal Optimizer state
  const [selectedGoalId, setSelectedGoalId] = useState('')
  const [customTargetUser, setCustomTargetUser] = useState('')
  const [customMonths, setCustomMonths] = useState(6)
  const [cfPlan, setCfPlan] = useState(null)
  const [cfLoading, setCfLoading] = useState(false)

  const loadInitial = useCallback(async () => {
    setLoading(true)
    setErrorMsg('')
    try {
      const [twinRes, scenRes] = await Promise.all([
        api.get('/intelligence/digital-twin'),
        api.get('/intelligence/scenarios'),
      ])
      setTwin(twinRes.data)
      setSavedScenarios(scenRes.data || [])
    } catch (err) {
      setErrorMsg(err.response?.data?.message || 'Failed to load Financial Digital Twin.')
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    loadInitial()
  }, [loadInitial])

  const buildPayload = () => ({
    income_delta: toUsd(Number(incomeDeltaUser) || 0, currency),
    rent_delta: toUsd(Number(rentDeltaUser) || 0, currency),
    extra_monthly_savings: toUsd(Number(extraSavingsUser) || 0, currency),
    one_off_purchase_amount: toUsd(Math.max(0, Number(oneOffAmountUser) || 0), currency),
    one_off_purchase_month: Number(oneOffMonth) || 1,
    horizon_months: Number(horizonMonths) || 12,
    category_pct_adjustments: pctAdj,
    stop_subscription_ids: stoppedSubIds,
  })

  const runSimulation = async () => {
    setSimLoading(true)
    setErrorMsg('')
    try {
      const res = await api.post('/intelligence/digital-twin/simulate', buildPayload())
      setSimResult(res.data)
    } catch (err) {
      setErrorMsg(err.response?.data?.message || 'Digital Twin simulation failed.')
    } finally {
      setSimLoading(false)
    }
  }

  const handleSaveScenario = async (e) => {
    e.preventDefault()
    if (!scenarioName.trim()) return
    setSavingScenario(true)
    try {
      await api.post('/intelligence/scenarios', {
        name: scenarioName.trim(),
        description: `Horizon ${horizonMonths}m | Income ${incomeDeltaUser >= 0 ? '+' : ''}${incomeDeltaUser} ${currency}`,
        parameters: buildPayload(),
      })
      setScenarioName('')
      const [scenRes, compRes] = await Promise.all([
        api.get('/intelligence/scenarios'),
        api.post('/intelligence/scenarios/compare', {}),
      ])
      setSavedScenarios(scenRes.data || [])
      setComparison(compRes.data)
    } catch (err) {
      setErrorMsg(err.response?.data?.message || 'Failed to save scenario.')
    } finally {
      setSavingScenario(false)
    }
  }

  const handleDeleteScenario = async (id) => {
    try {
      await api.delete(`/intelligence/scenarios/${id}`)
      setSavedScenarios(prev => prev.filter(s => s.id !== id))
      const compRes = await api.post('/intelligence/scenarios/compare', {})
      setComparison(compRes.data)
    } catch (err) {
      setErrorMsg('Failed to delete scenario.')
    }
  }

  const handleRunCounterfactual = async () => {
    setCfLoading(true)
    try {
      const body = {
        goalId: selectedGoalId ? Number(selectedGoalId) : null,
        targetAmount: !selectedGoalId && customTargetUser ? toUsd(Number(customTargetUser), currency) : null,
        targetMonths: Number(customMonths) || 6,
      }
      const res = await api.post('/intelligence/counterfactual-plan', body)
      setCfPlan(res.data)
    } catch (err) {
      setErrorMsg(err.response?.data?.message || 'Failed to compute counterfactual savings plan.')
    } finally {
      setCfLoading(false)
    }
  }

  const toggleSubscription = (id) => {
    setStoppedSubIds(prev => (prev.includes(id) ? prev.filter(x => x !== id) : [...prev, id]))
  }

  if (loading) {
    return (
      <div className="chart-card skeleton-card">
        <div className="skeleton skeleton-title" />
        <div className="skeleton" style={{ height: '240px', borderRadius: '12px' }} />
      </div>
    )
  }

  const baseProj = simResult?.baseline?.projection || twin?.baseline_12month_projection || []
  const simProj = simResult?.simulated?.projection || []
  const labels = baseProj.map(p => p.month)

  const balanceLineData = {
    labels,
    datasets: [
      {
        label: 'Current Plan Balance',
        data: baseProj.map(p => Number(convertUsd(p.ending_balance, currency).toFixed(2))),
        borderColor: CHART_THEME.text,
        backgroundColor: 'rgba(154, 169, 196, 0.12)',
        tension: 0.3,
        fill: false,
      },
      ...(simProj.length > 0
        ? [{
            label: 'Simulated Digital Twin Balance',
            data: simProj.map(p => Number(convertUsd(p.ending_balance, currency).toFixed(2))),
            borderColor: CHART_THEME.accent,
            backgroundColor: 'rgba(79, 140, 255, 0.18)',
            tension: 0.3,
            fill: true,
          }]
        : []),
    ],
  }

  const catKeys = Object.keys(twin?.category_spending || {})
  const categoryBarData = {
    labels: catKeys,
    datasets: [
      {
        label: 'Current Monthly Spend',
        data: catKeys.map(k => Number(convertUsd(twin?.category_spending?.[k] || 0, currency).toFixed(2))),
        backgroundColor: 'rgba(154, 169, 196, 0.55)',
      },
      ...(simResult?.simulated?.category_spending
        ? [{
            label: 'Simulated Monthly Spend',
            data: catKeys.map(k => Number(convertUsd(simResult.simulated.category_spending[k] || 0, currency).toFixed(2))),
            backgroundColor: CHART_THEME.accent,
          }]
        : []),
    ],
  }

  const chartOptions = {
    responsive: true,
    maintainAspectRatio: false,
    plugins: {
      legend: { labels: { color: CHART_THEME.text, font: { size: 11 } } },
    },
    scales: {
      x: { ticks: { color: CHART_THEME.text }, grid: { color: CHART_THEME.grid } },
      y: { ticks: { color: CHART_THEME.text }, grid: { color: CHART_THEME.grid } },
    },
  }

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '20px' }}>
      {/* ── Digital Twin Snapshot & Interactive Simulator ── */}
      <div className="chart-card">
        <div className="chart-header">
          <div>
            <h3 className="chart-title">
              <Cpu size={18} style={{ color: 'var(--accent-light)' }} />
              Personal Financial Digital Twin &amp; Interactive What-If Simulator
            </h3>
            <span className="chart-subtitle">
              Isolated simulation layer reflecting your real income, spending, subscriptions, and goals — never modifies actual transactions
            </span>
          </div>
          <span className="chip chip-info" style={{ fontSize: '11px' }}>Zero DB Mutation</span>
        </div>

        {errorMsg && (
          <div className="alert alert-error" style={{ marginBottom: '16px' }}>
            <AlertTriangle size={15} /> {errorMsg}
          </div>
        )}

        {/* Baseline Twin KPIs */}
        {twin && (
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))', gap: '12px', marginBottom: '20px' }}>
            <div style={{ padding: '12px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-md)', border: '1px solid var(--border-subtle)' }}>
              <div style={{ fontSize: '11px', color: 'var(--text-muted)' }}>Twin Current Balance</div>
              <div style={{ fontSize: '18px', fontWeight: '700', marginTop: '4px' }} className="tabular-nums">
                {formatCurrency(twin.current_balance, currency, 2, i18n.language)}
              </div>
            </div>
            <div style={{ padding: '12px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-md)', border: '1px solid var(--border-subtle)' }}>
              <div style={{ fontSize: '11px', color: 'var(--text-muted)' }}>Est. Monthly Income</div>
              <div style={{ fontSize: '18px', fontWeight: '700', color: 'var(--color-positive)', marginTop: '4px' }} className="tabular-nums">
                {formatCurrency(twin.monthly_income, currency, 2, i18n.language)}
              </div>
            </div>
            <div style={{ padding: '12px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-md)', border: '1px solid var(--border-subtle)' }}>
              <div style={{ fontSize: '11px', color: 'var(--text-muted)' }}>Monthly Total Outflow</div>
              <div style={{ fontSize: '18px', fontWeight: '700', color: 'var(--color-negative)', marginTop: '4px' }} className="tabular-nums">
                {formatCurrency(twin.monthly_total_expenses, currency, 2, i18n.language)}
              </div>
            </div>
            <div style={{ padding: '12px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-md)', border: '1px solid var(--border-subtle)' }}>
              <div style={{ fontSize: '11px', color: 'var(--text-muted)' }}>Baseline Monthly Savings</div>
              <div style={{ fontSize: '18px', fontWeight: '700', color: twin.monthly_savings >= 0 ? 'var(--color-positive)' : 'var(--color-negative)', marginTop: '4px' }} className="tabular-nums">
                {formatCurrency(twin.monthly_savings, currency, 2, i18n.language)} ({twin.savings_rate_pct}%)
              </div>
            </div>
          </div>
        )}

        {/* Interactive Controls */}
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(260px, 1fr))', gap: '16px', padding: '16px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-lg)', border: '1px solid var(--border-subtle)', marginBottom: '20px' }}>
          <div>
            <h4 style={{ fontSize: '13px', fontWeight: '700', marginBottom: '12px', display: 'flex', alignItems: 'center', gap: '6px' }}>
              <Sliders size={14} /> Income, Savings &amp; One-Off Shock ({symbol})
            </h4>
            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '10px' }}>
              <div>
                <label style={{ fontSize: '11px', color: 'var(--text-muted)' }}>Monthly Income Delta ({symbol})</label>
                <input type="number" className="input-field" value={incomeDeltaUser} onChange={e => setIncomeDeltaUser(e.target.value)} style={{ height: '34px', fontSize: '13px' }} />
              </div>
              <div>
                <label style={{ fontSize: '11px', color: 'var(--text-muted)' }}>Rent / Utilities Delta ({symbol})</label>
                <input type="number" className="input-field" value={rentDeltaUser} onChange={e => setRentDeltaUser(e.target.value)} style={{ height: '34px', fontSize: '13px' }} />
              </div>
              <div>
                <label style={{ fontSize: '11px', color: 'var(--text-muted)' }}>Extra Monthly Savings ({symbol})</label>
                <input type="number" className="input-field" value={extraSavingsUser} onChange={e => setExtraSavingsUser(e.target.value)} style={{ height: '34px', fontSize: '13px' }} />
              </div>
              <div>
                <label style={{ fontSize: '11px', color: 'var(--text-muted)' }}>One-Off Purchase ({symbol})</label>
                <input type="number" min="0" className="input-field" value={oneOffAmountUser} onChange={e => setOneOffAmountUser(e.target.value)} style={{ height: '34px', fontSize: '13px' }} />
              </div>
              <div>
                <label style={{ fontSize: '11px', color: 'var(--text-muted)' }}>Purchase Month (1-12)</label>
                <input type="number" min="1" max="12" className="input-field" value={oneOffMonth} onChange={e => setOneOffMonth(e.target.value)} style={{ height: '34px', fontSize: '13px' }} />
              </div>
              <div>
                <label style={{ fontSize: '11px', color: 'var(--text-muted)' }}>Horizon (Months)</label>
                <input type="number" min="3" max="36" className="input-field" value={horizonMonths} onChange={e => setHorizonMonths(e.target.value)} style={{ height: '34px', fontSize: '13px' }} />
              </div>
            </div>
          </div>

          <div>
            <h4 style={{ fontSize: '13px', fontWeight: '700', marginBottom: '10px' }}>Category Spending Adjustments (%)</h4>
            <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
              {SLIDER_CATEGORIES.map(c => (
                <div key={c.key} style={{ display: 'grid', gridTemplateColumns: '130px 1fr 48px', alignItems: 'center', gap: '8px' }}>
                  <span style={{ fontSize: '12px', color: 'var(--text-secondary)' }}>{c.label}</span>
                  <input
                    type="range"
                    min="-60"
                    max="60"
                    step="5"
                    value={pctAdj[c.key] || 0}
                    onChange={e => setPctAdj(prev => ({ ...prev, [c.key]: Number(e.target.value) }))}
                  />
                  <span style={{ fontSize: '12px', fontWeight: '700', textAlign: 'right', color: pctAdj[c.key] < 0 ? 'var(--color-positive)' : pctAdj[c.key] > 0 ? 'var(--color-negative)' : 'var(--text-muted)' }}>
                    {pctAdj[c.key] > 0 ? `+${pctAdj[c.key]}%` : `${pctAdj[c.key]}%`}
                  </span>
                </div>
              ))}
            </div>

            {twin?.subscriptions?.length > 0 && (
              <div style={{ marginTop: '12px' }}>
                <div style={{ fontSize: '11px', color: 'var(--text-muted)', marginBottom: '6px' }}>Simulate Cancelling Recurring Subscriptions:</div>
                <div style={{ display: 'flex', flexWrap: 'wrap', gap: '6px' }}>
                  {twin.subscriptions.map(s => {
                    const stopped = stoppedSubIds.includes(s.id)
                    return (
                      <button
                        key={s.id}
                        type="button"
                        onClick={() => toggleSubscription(s.id)}
                        className={stopped ? 'chip chip-pos' : 'chip chip-neutral'}
                        style={{ cursor: 'pointer', fontSize: '11px', border: '1px solid var(--border-subtle)' }}
                      >
                        {stopped ? `Stopped: ${s.name}` : `Active: ${s.name}`}
                      </button>
                    )
                  })}
                </div>
              </div>
            )}
          </div>
        </div>

        <div style={{ display: 'flex', gap: '12px', flexWrap: 'wrap', alignItems: 'center', marginBottom: '20px' }}>
          <button type="button" className="btn-primary" onClick={runSimulation} disabled={simLoading}>
            {simLoading ? 'Simulating Digital Twin...' : 'Run Digital Twin Simulation'}
          </button>

          <form onSubmit={handleSaveScenario} style={{ display: 'flex', gap: '8px', flex: 1, minWidth: '240px' }}>
            <input
              type="text"
              className="input-field"
              placeholder="Scenario name (e.g. Trim Dining 15%)"
              value={scenarioName}
              onChange={e => setScenarioName(e.target.value)}
              style={{ height: '38px', fontSize: '13px', flex: 1 }}
            />
            <button type="submit" className="btn-secondary" disabled={savingScenario || !scenarioName.trim()}>
              <Save size={14} /> Save Scenario
            </button>
          </form>
        </div>

        {/* Simulation Delta Summary */}
        {simResult && (
          <div style={{ padding: '16px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-lg)', border: '1px solid var(--accent-border)', marginBottom: '20px' }}>
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(170px, 1fr))', gap: '12px' }}>
              <div>
                <div style={{ fontSize: '11px', color: 'var(--text-muted)' }}>Simulated Monthly Savings</div>
                <div style={{ fontSize: '18px', fontWeight: '800', color: 'var(--accent-light)' }} className="tabular-nums">
                  {formatCurrency(simResult.simulated.monthly_savings, currency, 2, i18n.language)}
                </div>
              </div>
              <div>
                <div style={{ fontSize: '11px', color: 'var(--text-muted)' }}>Monthly Savings Delta</div>
                <div style={{ fontSize: '18px', fontWeight: '800', color: simResult.delta.monthly_savings_diff >= 0 ? 'var(--color-positive)' : 'var(--color-negative)' }} className="tabular-nums">
                  {simResult.delta.monthly_savings_diff >= 0 ? '+' : ''}
                  {formatCurrency(simResult.delta.monthly_savings_diff, currency, 2, i18n.language)}/mo
                </div>
              </div>
              <div>
                <div style={{ fontSize: '11px', color: 'var(--text-muted)' }}>Horizon End Balance</div>
                <div style={{ fontSize: '18px', fontWeight: '800' }} className="tabular-nums">
                  {formatCurrency(simResult.simulated.ending_balance, currency, 2, i18n.language)}
                </div>
              </div>
              <div>
                <div style={{ fontSize: '11px', color: 'var(--text-muted)' }}>Net Horizon Impact</div>
                <div style={{ fontSize: '18px', fontWeight: '800', color: simResult.delta.horizon_balance_diff >= 0 ? 'var(--color-positive)' : 'var(--color-negative)' }} className="tabular-nums">
                  {simResult.delta.horizon_balance_diff >= 0 ? '+' : ''}
                  {formatCurrency(simResult.delta.horizon_balance_diff, currency, 2, i18n.language)}
                </div>
              </div>
            </div>

            {simResult.potential_risks?.length > 0 && (
              <div className="alert alert-error" style={{ marginTop: '12px' }}>
                <AlertTriangle size={15} />
                <span>{simResult.potential_risks.join(' ')}</span>
              </div>
            )}

            {simResult.goal_completion_comparison?.length > 0 && (
              <div style={{ marginTop: '12px', display: 'flex', flexWrap: 'wrap', gap: '8px' }}>
                {simResult.goal_completion_comparison.map(g => (
                  <span key={g.goal_id} className="chip chip-neutral" style={{ fontSize: '11.5px' }}>
                    Goal "{g.goal_name}": {g.simulated_months ?? 'Indefinite'} mos
                    {g.months_earlier > 0 ? ` (${g.months_earlier} mos earlier)` : ''}
                  </span>
                ))}
              </div>
            )}
          </div>
        )}

        {/* Chart.js Visualizations */}
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(300px, 1fr))', gap: '16px' }}>
          <div style={{ height: '270px', padding: '12px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-md)' }}>
            <div style={{ fontSize: '12px', fontWeight: '700', marginBottom: '8px' }}>
              Long-Term Balance Trajectory ({currency})
            </div>
            <div style={{ height: '220px' }}>
              <Line data={balanceLineData} options={chartOptions} />
            </div>
          </div>

          <div style={{ height: '270px', padding: '12px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-md)' }}>
            <div style={{ fontSize: '12px', fontWeight: '700', marginBottom: '8px' }}>
              Current vs Simulated Category Outflow ({currency})
            </div>
            <div style={{ height: '220px' }}>
              <Bar data={categoryBarData} options={chartOptions} />
            </div>
          </div>
        </div>

        {/* Saved Scenarios Comparison */}
        {savedScenarios.length > 0 && (
          <div style={{ marginTop: '20px' }}>
            <h4 style={{ fontSize: '13px', fontWeight: '700', marginBottom: '10px' }}>Saved Scenarios</h4>
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: '10px' }}>
              {savedScenarios.map(s => (
                <div key={s.id} style={{ padding: '12px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-md)', border: '1px solid var(--border-subtle)', display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                  <div>
                    <div style={{ fontWeight: '700', fontSize: '13px' }}>{s.name}</div>
                    <div style={{ fontSize: '11px', color: 'var(--text-muted)' }}>{s.description}</div>
                  </div>
                  <button type="button" className="btn-icon-action" onClick={() => handleDeleteScenario(s.id)} title="Delete scenario">
                    <Trash2 size={14} />
                  </button>
                </div>
              ))}
            </div>
            {comparison?.scenarios?.length > 0 && (
              <div style={{ marginTop: '12px', overflowX: 'auto' }}>
                <table className="tx-table">
                  <thead>
                    <tr>
                      <th>Scenario</th>
                      <th>Sim. Monthly Savings</th>
                      <th>Sim. Ending Balance</th>
                      <th>Net Horizon Impact</th>
                    </tr>
                  </thead>
                  <tbody>
                    {comparison.scenarios.map(c => (
                      <tr key={c.id}>
                        <td style={{ fontWeight: '600' }}>{c.name}</td>
                        <td>{formatCurrency(c.simulated_monthly_savings, currency, 2, i18n.language)}</td>
                        <td>{formatCurrency(c.simulated_ending_balance, currency, 2, i18n.language)}</td>
                        <td style={{ color: c.horizon_balance_diff >= 0 ? 'var(--color-positive)' : 'var(--color-negative)', fontWeight: '700' }}>
                          {c.horizon_balance_diff >= 0 ? '+' : ''}{formatCurrency(c.horizon_balance_diff, currency, 2, i18n.language)}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </div>
        )}
      </div>

      {/* ── Module 9: Constrained Counterfactual Savings Optimizer ── */}
      <div className="chart-card">
        <div className="chart-header">
          <div>
            <h3 className="chart-title">
              <Sparkles size={18} style={{ color: 'var(--accent-light)' }} />
              Counterfactual Savings Strategy &amp; Constrained Optimizer
            </h3>
            <span className="chart-subtitle">
              Linear programming (SciPy HiGHS) calculates feasible category adjustments to achieve your goal on schedule
            </span>
          </div>
        </div>

        <div style={{ display: 'flex', gap: '12px', flexWrap: 'wrap', alignItems: 'end', marginBottom: '16px' }}>
          <div style={{ minWidth: '210px', flex: 1 }}>
            <label style={{ fontSize: '11px', color: 'var(--text-muted)' }}>Select Savings Goal (or Custom Target)</label>
            <select className="input-field" value={selectedGoalId} onChange={e => setSelectedGoalId(e.target.value)} style={{ height: '36px', fontSize: '13px' }}>
              <option value="">-- Custom Savings Target --</option>
              {goals.map(g => (
                <option key={g.id} value={g.id}>
                  {g.name} (Remaining: {formatCurrency(g.remainingAmount, currency, 2, i18n.language)})
                </option>
              ))}
            </select>
          </div>

          {!selectedGoalId && (
            <div style={{ minWidth: '150px' }}>
              <label style={{ fontSize: '11px', color: 'var(--text-muted)' }}>Target Amount ({symbol})</label>
              <input
                type="number"
                className="input-field"
                placeholder="50000"
                value={customTargetUser}
                onChange={e => setCustomTargetUser(e.target.value)}
                style={{ height: '36px', fontSize: '13px' }}
              />
            </div>
          )}

          <div style={{ width: '140px' }}>
            <label style={{ fontSize: '11px', color: 'var(--text-muted)' }}>Target Months</label>
            <input
              type="number"
              min="1"
              max="60"
              className="input-field"
              value={customMonths}
              onChange={e => setCustomMonths(e.target.value)}
              style={{ height: '36px', fontSize: '13px' }}
            />
          </div>

          <button type="button" className="btn-primary" onClick={handleRunCounterfactual} disabled={cfLoading}>
            <Target size={15} /> {cfLoading ? 'Optimizing...' : 'Generate Counterfactual Plan'}
          </button>
        </div>

        {cfPlan && (
          <div style={{ padding: '16px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-lg)', border: '1px solid var(--border-subtle)' }}>
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: '8px', marginBottom: '10px' }}>
              <span className={cfPlan.feasible ? 'chip chip-pos' : 'chip chip-warn'}>
                {cfPlan.feasible ? <CheckCircle2 size={13} /> : <AlertTriangle size={13} />}
                {cfPlan.status}
              </span>
              <span style={{ fontSize: '12px', color: 'var(--text-secondary)' }}>
                Required: <strong>{formatCurrency(cfPlan.required_monthly_savings, currency, 2, i18n.language)}/mo</strong>
                {' · '}Simulated: <strong>{formatCurrency(cfPlan.simulated_monthly_savings, currency, 2, i18n.language)}/mo</strong>
              </span>
            </div>

            <p style={{ fontSize: '13.5px', fontWeight: '600', marginBottom: '12px' }}>
              {cfPlan.counterfactual_summary}
            </p>

            {cfPlan.recommended_cuts?.length > 0 && (
              <div style={{ display: 'flex', flexDirection: 'column', gap: '8px', marginBottom: '12px' }}>
                {cfPlan.recommended_cuts.map(cut => (
                  <div key={cut.category} style={{ display: 'flex', justifyContent: 'space-between', padding: '8px 12px', background: 'var(--bg-primary)', borderRadius: 'var(--radius-sm)', fontSize: '13px' }}>
                    <span><strong>{cut.category}</strong> ({cut.reduction_pct}% cut)</span>
                    <span style={{ color: 'var(--color-positive)', fontWeight: '700' }}>
                      -{formatCurrency(cut.suggested_monthly_cut, currency, 2, i18n.language)}/mo
                    </span>
                  </div>
                ))}
              </div>
            )}

            {cfPlan.alternative_options?.length > 0 && (
              <div style={{ fontSize: '12px', color: 'var(--text-secondary)' }}>
                <strong>Alternative Feasible Paths:</strong>
                <ul style={{ marginTop: '6px', paddingLeft: '18px' }}>
                  {cfPlan.alternative_options.map((alt, i) => (
                    <li key={i}>{alt.description}</li>
                  ))}
                </ul>
              </div>
            )}
          </div>
        )}
      </div>
    </div>
  )
}

export default DigitalTwinPanel
