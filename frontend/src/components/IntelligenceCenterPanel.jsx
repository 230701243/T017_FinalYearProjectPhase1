import React, { useState, useEffect, useCallback } from 'react'
import { Bar, Line } from 'react-chartjs-2'
import {
  ShieldAlert,
  TrendingUp,
  Activity,
  Brain,
  Repeat,
  CheckCircle2,
  AlertTriangle,
  Sparkles,
  RefreshCw,
} from 'lucide-react'
import { useTranslation } from 'react-i18next'
import api from '../api/axios'
import { useAuth } from '../context/AuthContext'
import { formatCurrency } from '../utils/currency'
import { CHART_THEME } from '../utils/chartSetup'

function IntelligenceCenterPanel({ onDataChanged }) {
  const { i18n } = useTranslation()
  const { user } = useAuth()
  const currency = user?.preferredCurrency || 'USD'

  const [forecast, setForecast] = useState(null)
  const [anomalies, setAnomalies] = useState(null)
  const [earlyWarning, setEarlyWarning] = useState(null)
  const [resilience, setResilience] = useState(null)
  const [recurring, setRecurring] = useState(null)
  const [behaviour, setBehaviour] = useState(null)

  const [shapTab, setShapTab] = useState('categorize')
  const [shapDesc, setShapDesc] = useState('Swiggy dinner order')
  const [shapCatRes, setShapCatRes] = useState(null)
  const [shapForecastRes, setShapForecastRes] = useState(null)
  const [shapAnomalyRes, setShapAnomalyRes] = useState(null)

  const [monthlyDebtUser, setMonthlyDebtUser] = useState('')
  const [loading, setLoading] = useState(true)
  const [errorMsg, setErrorMsg] = useState('')

  const loadAll = useCallback(async () => {
    setLoading(true)
    setErrorMsg('')
    try {
      const [fcRes, anRes, ewRes, resRes, recRes, behRes] = await Promise.all([
        api.get('/intelligence/forecast'),
        api.get('/intelligence/anomalies'),
        api.get('/intelligence/early-warning'),
        api.get('/intelligence/resilience-score'),
        api.get('/intelligence/recurring'),
        api.get('/intelligence/behaviour'),
      ])
      setForecast(fcRes.data)
      setAnomalies(anRes.data)
      setEarlyWarning(ewRes.data)
      setResilience(resRes.data)
      setRecurring(recRes.data)
      setBehaviour(behRes.data)
    } catch (err) {
      setErrorMsg(err.response?.data?.message || 'Failed to load intelligence modules.')
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    loadAll()
  }, [loadAll])

  const handleAcknowledgeAnomaly = async (id) => {
    try {
      await api.post(`/intelligence/anomalies/${id}/acknowledge`)
      const res = await api.get('/intelligence/anomalies')
      setAnomalies(res.data)
    } catch {
      setErrorMsg('Failed to acknowledge alert.')
    }
  }

  const handleRecalcResilience = async () => {
    try {
      const params = monthlyDebtUser !== '' ? { monthlyDebtPayment: Number(monthlyDebtUser) } : {}
      const res = await api.get('/intelligence/resilience-score', { params })
      setResilience(res.data)
    } catch {
      setErrorMsg('Failed to compute resilience score.')
    }
  }

  const handleConfirmRecurring = async (cand) => {
    try {
      await api.post('/intelligence/recurring/confirm', {
        name: cand.display_name,
        amount: cand.estimated_amount,
        category: cand.category,
        billingCycle: cand.billing_cycle,
        dueDay: cand.due_day,
      })
      const rec = await api.get('/intelligence/recurring')
      setRecurring(rec.data)
      if (onDataChanged) onDataChanged()
    } catch {
      setErrorMsg('Failed to confirm recurring pattern.')
    }
  }

  const handleDismissRecurring = async (merchant) => {
    try {
      await api.post('/intelligence/recurring/dismiss', { normalizedMerchant: merchant })
      const rec = await api.get('/intelligence/recurring')
      setRecurring(rec.data)
    } catch {
      setErrorMsg('Failed to dismiss recurring pattern.')
    }
  }

  const runShapExplain = async () => {
    try {
      if (shapTab === 'categorize') {
        const res = await api.post('/intelligence/explain/categorize', { description: shapDesc, amount: 20.0 })
        setShapCatRes(res.data)
      } else if (shapTab === 'forecast') {
        const res = await api.get('/intelligence/explain/forecast')
        setShapForecastRes(res.data)
      } else {
        const res = await api.get('/intelligence/explain/anomaly')
        setShapAnomalyRes(res.data)
      }
    } catch {
      setErrorMsg('Failed to compute SHAP explanation.')
    }
  }

  if (loading) {
    return (
      <div className="chart-card skeleton-card">
        <div className="skeleton skeleton-title" />
        <div className="skeleton" style={{ height: '260px', borderRadius: '12px' }} />
      </div>
    )
  }

  const activeShap = shapTab === 'categorize' ? shapCatRes : shapTab === 'forecast' ? shapForecastRes : shapAnomalyRes
  const shapContribs = activeShap?.local_contributions || []

  const shapBarData = {
    labels: shapContribs.map(c => c.feature),
    datasets: [{
      label: 'SHAP Contribution',
      data: shapContribs.map(c => c.shap_value),
      backgroundColor: shapContribs.map(c => (c.shap_value >= 0 ? CHART_THEME.accent : CHART_THEME.negative)),
    }],
  }

  const avpRows = forecast?.actual_vs_predicted || []
  const avpChartData = {
    labels: avpRows.map(r => r.month),
    datasets: [
      { label: 'Actual Expense', data: avpRows.map(r => r.actual), borderColor: CHART_THEME.positive, tension: 0.3 },
      { label: `Predicted (${forecast?.selected_model || 'ML'})`, data: avpRows.map(r => r.predicted), borderColor: CHART_THEME.accent, tension: 0.3 },
      { label: 'Baseline Avg', data: avpRows.map(r => r.baseline_predicted), borderColor: CHART_THEME.warning, borderDash: [5, 5], tension: 0.3 },
    ],
  }

  const chartOpts = {
    responsive: true,
    maintainAspectRatio: false,
    plugins: { legend: { labels: { color: CHART_THEME.text, font: { size: 11 } } } },
    scales: {
      x: { ticks: { color: CHART_THEME.text }, grid: { color: CHART_THEME.grid } },
      y: { ticks: { color: CHART_THEME.text }, grid: { color: CHART_THEME.grid } },
    },
  }

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '20px' }}>
      {errorMsg && (
        <div className="alert alert-error">
          <AlertTriangle size={15} /> {errorMsg}
        </div>
      )}

      {/* ── Row 1: Resilience Score + Early Warning ── */}
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(340px, 1fr))', gap: '20px' }}>
        {resilience && (
          <div className="chart-card">
            <div className="chart-header">
              <div>
                <h3 className="chart-title">
                  <Activity size={18} style={{ color: 'var(--accent-light)' }} />
                  Financial Resilience Score
                </h3>
                <span className="chart-subtitle">Documented 0-100 indicator (not a credit score)</span>
              </div>
              <span className={`chip ${resilience.total_score >= 70 ? 'chip-pos' : resilience.total_score >= 45 ? 'chip-warn' : 'chip-neg'}`}>
                {resilience.total_score} / 100 ({resilience.grade})
              </span>
            </div>

            <div style={{ display: 'flex', gap: '8px', alignItems: 'center', marginBottom: '12px' }}>
              <input
                type="number"
                className="input-field"
                placeholder="Optional monthly debt payment (USD)"
                value={monthlyDebtUser}
                onChange={e => setMonthlyDebtUser(e.target.value)}
                style={{ height: '32px', fontSize: '12px', flex: 1 }}
              />
              <button type="button" className="btn-secondary" onClick={handleRecalcResilience} style={{ height: '32px', fontSize: '12px' }}>
                <RefreshCw size={12} /> Recalculate
              </button>
            </div>

            <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
              {resilience.factors?.map(f => (
                <div key={f.factor} style={{ fontSize: '12.5px' }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', marginBottom: '2px' }}>
                    <span style={{ fontWeight: '600' }}>{f.factor}</span>
                    <span className="tabular-nums">{f.score} / {f.max_score}</span>
                  </div>
                  <div style={{ height: '6px', background: 'var(--surface-raised)', borderRadius: '999px', overflow: 'hidden' }}>
                    <div style={{ width: `${Math.min(100, f.pct)}%`, height: '100%', background: f.pct >= 65 ? 'var(--color-positive)' : f.pct >= 40 ? 'var(--color-warning)' : 'var(--color-negative)' }} />
                  </div>
                </div>
              ))}
            </div>

            <p style={{ fontSize: '11px', color: 'var(--text-muted)', marginTop: '12px' }}>
              {resilience.disclaimer}
            </p>
          </div>
        )}

        {earlyWarning && (
          <div className="chart-card">
            <div className="chart-header">
              <div>
                <h3 className="chart-title">
                  <ShieldAlert size={18} style={{ color: 'var(--color-warning)' }} />
                  Cash-Flow Crisis Early Warning
                </h3>
                <span className="chart-subtitle">{earlyWarning.methodology}</span>
              </div>
              <span className={`chip ${earlyWarning.risk_level === 'LOW' ? 'chip-pos' : earlyWarning.risk_level === 'MEDIUM' ? 'chip-warn' : 'chip-neg'}`}>
                {earlyWarning.risk_level} ({earlyWarning.risk_score}/100)
              </span>
            </div>

            {earlyWarning.warnings?.length === 0 ? (
              <div className="alert" style={{ background: 'var(--color-positive-subtle)', border: '1px solid var(--color-positive-border)', color: 'var(--color-positive)' }}>
                <CheckCircle2 size={15} /> No early-warning cash-flow deficit triggers active.
              </div>
            ) : (
              <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
                {earlyWarning.warnings?.map((w, i) => (
                  <div key={i} style={{ padding: '10px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-sm)', borderLeft: `3px solid ${w.severity === 'HIGH' ? 'var(--color-negative)' : 'var(--color-warning)'}` }}>
                    <div style={{ fontWeight: '700', fontSize: '12.5px' }}>{w.code} ({w.severity})</div>
                    <div style={{ fontSize: '12px', color: 'var(--text-secondary)' }}>{w.message}</div>
                    <div style={{ fontSize: '11.5px', color: 'var(--accent-light)', marginTop: '3px' }}>Action: {w.recommended_action}</div>
                  </div>
                ))}
              </div>
            )}

            <p style={{ fontSize: '11px', color: 'var(--text-muted)', marginTop: '12px' }}>
              {earlyWarning.limitations}
            </p>
          </div>
        )}
      </div>

      {/* ── Row 2: Chronological Forecasting & Actual vs Predicted ── */}
      {forecast && (
        <div className="chart-card">
          <div className="chart-header">
            <div>
              <h3 className="chart-title">
                <TrendingUp size={18} style={{ color: 'var(--accent-light)' }} />
                Chronological Expense Forecast ({forecast.next_month})
              </h3>
              <span className="chart-subtitle">
                Selected Model: {forecast.selected_model} · Data: {forecast.data_sufficiency} · {forecast.methodology_note}
              </span>
            </div>
            <span className={`chip ${forecast.cash_flow_outlook === 'SURPLUS' ? 'chip-pos' : 'chip-neg'}`}>
              {forecast.cash_flow_outlook}
            </span>
          </div>

          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(170px, 1fr))', gap: '12px', marginBottom: '16px' }}>
            <div style={{ padding: '12px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-md)' }}>
              <div style={{ fontSize: '11px', color: 'var(--text-muted)' }}>Predicted Total Expense</div>
              <div style={{ fontSize: '18px', fontWeight: '800', color: 'var(--color-negative)' }}>
                {formatCurrency(forecast.predicted_total_expense, currency, 2, i18n.language)}
              </div>
            </div>
            <div style={{ padding: '12px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-md)' }}>
              <div style={{ fontSize: '11px', color: 'var(--text-muted)' }}>90% Confidence Interval</div>
              <div style={{ fontSize: '14px', fontWeight: '700', marginTop: '4px' }}>
                {formatCurrency(forecast.confidence_interval_90?.[0] || 0, currency, 0, i18n.language)} – {formatCurrency(forecast.confidence_interval_90?.[1] || 0, currency, 0, i18n.language)}
              </div>
            </div>
            <div style={{ padding: '12px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-md)' }}>
              <div style={{ fontSize: '11px', color: 'var(--text-muted)' }}>Expected Savings</div>
              <div style={{ fontSize: '18px', fontWeight: '800', color: forecast.expected_savings >= 0 ? 'var(--color-positive)' : 'var(--color-negative)' }}>
                {formatCurrency(forecast.expected_savings, currency, 2, i18n.language)}
              </div>
            </div>
          </div>

          {avpRows.length > 0 && (
            <div style={{ height: '240px', padding: '10px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-md)' }}>
              <Line data={avpChartData} options={chartOpts} />
            </div>
          )}
        </div>
      )}

      {/* ── Row 3: Personalized Anomaly Detection + SHAP Explainability ── */}
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(340px, 1fr))', gap: '20px' }}>
        <div className="chart-card">
          <div className="chart-header">
            <div>
              <h3 className="chart-title">
                <AlertTriangle size={18} style={{ color: 'var(--color-negative)' }} />
                Personalized Anomaly Alerts ({anomalies?.active_alert_count || 0} active)
              </h3>
              <span className="chart-subtitle">{anomalies?.methodology_note}</span>
            </div>
          </div>

          {!anomalies?.alerts?.length ? (
            <div style={{ fontSize: '13px', color: 'var(--text-muted)' }}>No unusual spending anomalies detected against your personal baseline.</div>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: '10px', maxHeight: '320px', overflowY: 'auto' }}>
              {anomalies.alerts.map(a => (
                <div key={a.id} style={{ padding: '10px 12px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-md)', border: '1px solid var(--border-subtle)', opacity: a.acknowledged ? 0.6 : 1 }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '4px' }}>
                    <span className={`chip ${a.severity === 'HIGH' ? 'chip-neg' : 'chip-warn'}`} style={{ fontSize: '10.5px' }}>
                      {a.anomalyType} · {a.severity}
                    </span>
                    <span style={{ fontSize: '10.5px', color: 'var(--text-muted)' }}>Unusual Activity (Not Confirmed Fraud)</span>
                  </div>
                  <div style={{ fontSize: '12.5px', fontWeight: '600' }}>{a.reason}</div>
                  <div style={{ fontSize: '11.5px', color: 'var(--text-secondary)', marginTop: '3px' }}>
                    Expected: {formatCurrency(a.expectedMin, currency, 2, i18n.language)} – {formatCurrency(a.expectedMax, currency, 2, i18n.language)}
                    {' · '}Actual: <strong>{formatCurrency(a.actualAmount, currency, 2, i18n.language)}</strong>
                  </div>
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginTop: '6px' }}>
                    <span style={{ fontSize: '11px', color: 'var(--accent-light)' }}>{a.suggestedAction}</span>
                    {!a.acknowledged && (
                      <button type="button" className="btn-secondary" onClick={() => handleAcknowledgeAnomaly(a.id)} style={{ padding: '4px 10px', fontSize: '11px' }}>
                        Acknowledge
                      </button>
                    )}
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>

        {/* SHAP Explainability Card */}
        <div className="chart-card">
          <div className="chart-header">
            <div>
              <h3 className="chart-title">
                <Sparkles size={18} style={{ color: 'var(--accent-light)' }} />
                Explainable AI (SHAP Feature Contributions)
              </h3>
              <span className="chart-subtitle">Genuine LinearExplainer &amp; TreeExplainer attributions</span>
            </div>
          </div>

          <div style={{ display: 'flex', gap: '8px', marginBottom: '12px', flexWrap: 'wrap' }}>
            {['categorize', 'forecast', 'anomaly'].map(tab => (
              <button
                key={tab}
                type="button"
                className={shapTab === tab ? 'btn-primary' : 'btn-secondary'}
                onClick={() => setShapTab(tab)}
                style={{ padding: '6px 12px', fontSize: '12px' }}
              >
                {tab === 'categorize' ? 'Categorization SHAP' : tab === 'forecast' ? 'Forecast SHAP' : 'Anomaly SHAP'}
              </button>
            ))}
          </div>

          {shapTab === 'categorize' && (
            <input
              type="text"
              className="input-field"
              value={shapDesc}
              onChange={e => setShapDesc(e.target.value)}
              placeholder="Transaction description to explain..."
              style={{ height: '34px', fontSize: '12.5px', marginBottom: '10px' }}
            />
          )}

          <button type="button" className="btn-primary" onClick={runShapExplain} style={{ marginBottom: '12px', fontSize: '12.5px' }}>
            Compute Real SHAP Explanation
          </button>

          {activeShap && (
            <div>
              <p style={{ fontSize: '12.5px', fontWeight: '600', marginBottom: '8px' }}>{activeShap.natural_language_summary}</p>
              {shapContribs.length > 0 && (
                <div style={{ height: '200px', background: 'var(--surface-raised)', padding: '8px', borderRadius: 'var(--radius-sm)' }}>
                  <Bar data={shapBarData} options={{ ...chartOpts, indexAxis: 'y' }} />
                </div>
              )}
            </div>
          )}
        </div>
      </div>

      {/* ── Row 4: Recurring Intelligence + Adaptive Behaviour Learning ── */}
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(340px, 1fr))', gap: '20px' }}>
        {recurring && (
          <div className="chart-card">
            <div className="chart-header">
              <div>
                <h3 className="chart-title">
                  <Repeat size={18} style={{ color: 'var(--accent-light)' }} />
                  Recurring Payment Intelligence
                </h3>
                <span className="chart-subtitle">
                  Monthly: {formatCurrency(recurring.confirmed_monthly_commitment, currency, 2, i18n.language)} · Annual: {formatCurrency(recurring.confirmed_annual_commitment, currency, 2, i18n.language)}
                </span>
              </div>
            </div>

            {recurring.cost_increase_warnings?.map((w, i) => (
              <div key={i} className="alert alert-error" style={{ marginBottom: '8px', fontSize: '12px' }}>
                <AlertTriangle size={14} /> {w.message}
              </div>
            ))}

            {recurring.detected_candidates?.length > 0 ? (
              <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
                <div style={{ fontSize: '12px', fontWeight: '700' }}>Detected Recurring Candidates (Verify to Track):</div>
                {recurring.detected_candidates.map(c => (
                  <div key={c.normalized_merchant} style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', padding: '8px 10px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-sm)' }}>
                    <div>
                      <div style={{ fontWeight: '600', fontSize: '13px' }}>{c.display_name} ({c.billing_cycle})</div>
                      <div style={{ fontSize: '11px', color: 'var(--text-muted)' }}>
                        ~{formatCurrency(c.estimated_amount, currency, 2, i18n.language)} · Next expected: {c.next_expected_date}
                      </div>
                    </div>
                    <div style={{ display: 'flex', gap: '6px' }}>
                      <button type="button" className="btn-primary" onClick={() => handleConfirmRecurring(c)} style={{ padding: '4px 10px', fontSize: '11px' }}>Confirm</button>
                      <button type="button" className="btn-secondary" onClick={() => handleDismissRecurring(c.normalized_merchant)} style={{ padding: '4px 10px', fontSize: '11px' }}>Dismiss</button>
                    </div>
                  </div>
                ))}
              </div>
            ) : (
              <div style={{ fontSize: '12.5px', color: 'var(--text-muted)' }}>No unconfirmed recurring patterns detected in transaction history.</div>
            )}
          </div>
        )}

        {behaviour && (
          <div className="chart-card">
            <div className="chart-header">
              <div>
                <h3 className="chart-title">
                  <Brain size={18} style={{ color: 'var(--accent-light)' }} />
                  Adaptive Financial Behaviour &amp; Drift
                </h3>
                <span className="chart-subtitle">K-Means Behavioural Pattern &amp; Jensen-Shannon Concept Drift</span>
              </div>
              <span className={`chip ${behaviour.drift_monitoring?.drift_detected ? 'chip-warn' : 'chip-info'}`}>
                {behaviour.drift_monitoring?.status}
              </span>
            </div>

            <div style={{ padding: '12px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-md)', marginBottom: '10px' }}>
              <div style={{ fontSize: '15px', fontWeight: '700', color: 'var(--accent-light)' }}>{behaviour.analytical_pattern}</div>
              <div style={{ fontSize: '12.5px', color: 'var(--text-secondary)', marginTop: '4px' }}>{behaviour.analytical_description}</div>
            </div>

            {behaviour.behaviour_metrics && (
              <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '8px', fontSize: '12px' }}>
                <div>Essential Share: <strong>{behaviour.behaviour_metrics.essential_spend_pct}%</strong></div>
                <div>Discretionary Share: <strong>{behaviour.behaviour_metrics.discretionary_spend_pct}%</strong></div>
                <div>Volatility (CV): <strong>{behaviour.behaviour_metrics.spending_volatility_cv}</strong></div>
                <div>Months Observed: <strong>{behaviour.behaviour_metrics.months_observed}</strong></div>
              </div>
            )}

            <p style={{ fontSize: '11.5px', color: 'var(--text-muted)', marginTop: '10px' }}>
              {behaviour.drift_monitoring?.note || behaviour.drift_monitoring?.recommendation}
            </p>
          </div>
        )}
      </div>
    </div>
  )
}

export default IntelligenceCenterPanel
