import React, { useState, useEffect, useCallback } from 'react'
import { Bar } from 'react-chartjs-2'
import { FlaskConical, Plus, Trash2, Play, AlertTriangle } from 'lucide-react'
import api from '../api/axios'
import { CHART_THEME } from '../utils/chartSetup'

const EXPENSE_CATEGORIES = [
  'Food & Dining',
  'Utilities & Bills',
  'Shopping & Tech',
  'Transportation',
  'Entertainment',
  'Subscriptions',
  'Healthcare',
  'Insurance',
  'Investments',
]

function ResearchEvalPanel() {
  const [rules, setRules] = useState([])
  const [mappings, setMappings] = useState([])
  const [ruleName, setRuleName] = useState('')
  const [pattern, setPattern] = useState('')
  const [matchType, setMatchType] = useState('CONTAINS')
  const [targetCategory, setTargetCategory] = useState('Food & Dining')

  const [catEval, setCatEval] = useState(null)
  const [fcEval, setFcEval] = useState(null)
  const [anomEval, setAnomEval] = useState(null)
  const [clustEval, setClustEval] = useState(null)
  const [ablationEval, setAblationEval] = useState(null)
  const [running, setRunning] = useState(false)
  const [errorMsg, setErrorMsg] = useState('')

  const loadRulesAndMemory = useCallback(async () => {
    try {
      const [rRes, mRes] = await Promise.all([
        api.get('/categories/rules'),
        api.get('/categories/merchant-mappings'),
      ])
      setRules(rRes.data || [])
      setMappings(mRes.data || [])
    } catch {
      // ignore initial load error
    }
  }, [])

  useEffect(() => {
    loadRulesAndMemory()
  }, [loadRulesAndMemory])

  const handleAddRule = async (e) => {
    e.preventDefault()
    if (!ruleName.trim() || !pattern.trim()) return
    setErrorMsg('')
    try {
      await api.post('/categories/rules', {
        ruleName: ruleName.trim(),
        pattern: pattern.trim(),
        matchType,
        targetCategory,
        transactionType: 'EXPENSE',
        priority: 5,
      })
      setRuleName('')
      setPattern('')
      loadRulesAndMemory()
    } catch (err) {
      setErrorMsg(err.response?.data?.message || 'Failed to create rule.')
    }
  }

  const handleDeleteRule = async (id) => {
    await api.delete(`/categories/rules/${id}`)
    loadRulesAndMemory()
  }

  const handleDeleteMapping = async (id) => {
    await api.delete(`/categories/merchant-mappings/${id}`)
    loadRulesAndMemory()
  }

  const runAllExperiments = async () => {
    setRunning(true)
    setErrorMsg('')
    try {
      const [cRes, fRes, aRes, clRes, abRes] = await Promise.all([
        api.post('/categories/evaluate?transactionType=EXPENSE'),
        api.post('/intelligence/forecast/evaluate'),
        api.post('/intelligence/anomalies/evaluate'),
        api.post('/intelligence/behaviour/evaluate'),
        api.post('/intelligence/research/ablation?transactionType=EXPENSE'),
      ])
      setCatEval(cRes.data)
      setFcEval(fRes.data)
      setAnomEval(aRes.data)
      setClustEval(clRes.data)
      setAblationEval(abRes.data)
    } catch (err) {
      setErrorMsg(err.response?.data?.message || 'Failed to execute research benchmarks.')
    } finally {
      setRunning(false)
    }
  }

  const catChartData = catEval?.models?.length
    ? {
        labels: catEval.models.map(m => m.model_name),
        datasets: [
          { label: 'Accuracy', data: catEval.models.map(m => m.accuracy), backgroundColor: CHART_THEME.accent },
          { label: 'Macro F1', data: catEval.models.map(m => m.macro_f1), backgroundColor: CHART_THEME.positive },
        ],
      }
    : null

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '20px' }}>
      {errorMsg && (
        <div className="alert alert-error">
          <AlertTriangle size={15} /> {errorMsg}
        </div>
      )}

      {/* ── Custom Rules & Learned Merchant Memory ── */}
      <div className="chart-card">
        <div className="chart-header">
          <div>
            <h3 className="chart-title">Personalized Categorization Rules &amp; Merchant Memory</h3>
            <span className="chart-subtitle">
              Pipeline priority: Manual Selection → User Rules → Learned Merchant Memory → Built-in Dictionary → ML Classifier
            </span>
          </div>
        </div>

        <form onSubmit={handleAddRule} style={{ display: 'flex', gap: '10px', flexWrap: 'wrap', marginBottom: '16px' }}>
          <input type="text" className="input-field" placeholder="Rule Name (e.g. Local Cafe)" value={ruleName} onChange={e => setRuleName(e.target.value)} style={{ flex: 1, minWidth: '150px' }} />
          <input type="text" className="input-field" placeholder="Keyword / Regex Pattern" value={pattern} onChange={e => setPattern(e.target.value)} style={{ flex: 1, minWidth: '150px' }} />
          <select className="input-field" value={matchType} onChange={e => setMatchType(e.target.value)}>
            <option value="CONTAINS">CONTAINS</option>
            <option value="MERCHANT">MERCHANT</option>
            <option value="EXACT">EXACT</option>
            <option value="REGEX">REGEX</option>
          </select>
          <select className="input-field" value={targetCategory} onChange={e => setTargetCategory(e.target.value)}>
            {EXPENSE_CATEGORIES.map(c => <option key={c} value={c}>{c}</option>)}
          </select>
          <button type="submit" className="btn-primary"><Plus size={14} /> Add Rule</button>
        </form>

        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(280px, 1fr))', gap: '16px' }}>
          <div>
            <h4 style={{ fontSize: '13px', fontWeight: '700', marginBottom: '8px' }}>User-Defined Rules ({rules.length})</h4>
            {rules.length === 0 ? (
              <div style={{ fontSize: '12px', color: 'var(--text-muted)' }}>No custom rules yet.</div>
            ) : (
              rules.map(r => (
                <div key={r.id} style={{ display: 'flex', justifyContent: 'space-between', padding: '8px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-sm)', marginBottom: '6px', fontSize: '12.5px' }}>
                  <span><strong>{r.ruleName}</strong>: "{r.pattern}" ({r.matchType}) → {r.targetCategory}</span>
                  <button type="button" className="btn-icon-action" onClick={() => handleDeleteRule(r.id)}><Trash2 size={13} /></button>
                </div>
              ))
            )}
          </div>

          <div>
            <h4 style={{ fontSize: '13px', fontWeight: '700', marginBottom: '8px' }}>Learned Merchant Memory ({mappings.length})</h4>
            {mappings.length === 0 ? (
              <div style={{ fontSize: '12px', color: 'var(--text-muted)' }}>Correct a transaction category to auto-learn merchant mappings.</div>
            ) : (
              mappings.map(m => (
                <div key={m.id} style={{ display: 'flex', justifyContent: 'space-between', padding: '8px', background: 'var(--surface-raised)', borderRadius: 'var(--radius-sm)', marginBottom: '6px', fontSize: '12.5px' }}>
                  <span><strong>{m.displayMerchant}</strong> → {m.category} (confirmed {m.confirmationCount}x)</span>
                  <button type="button" className="btn-icon-action" onClick={() => handleDeleteMapping(m.id)}><Trash2 size={13} /></button>
                </div>
              ))
            )}
          </div>
        </div>
      </div>

      {/* ── Research Benchmark & Ablation Lab ── */}
      <div className="chart-card">
        <div className="chart-header">
          <div>
            <h3 className="chart-title">
              <FlaskConical size={18} style={{ color: 'var(--accent-light)' }} />
              Reproducible ML Evaluation &amp; Ablation Lab
            </h3>
            <span className="chart-subtitle">
              Evaluates real scikit-learn models on user history (when sufficient) or explicitly labeled synthetic benchmarks — never fabricated
            </span>
          </div>
          <button type="button" className="btn-primary" onClick={runAllExperiments} disabled={running}>
            <Play size={14} /> {running ? 'Running Experiments...' : 'Run All Model Benchmarks'}
          </button>
        </div>

        {catEval && (
          <div style={{ marginTop: '14px' }}>
            <div style={{ fontSize: '13px', fontWeight: '700', marginBottom: '8px' }}>
              1. Categorization Comparison ({catEval.dataset_type} · {catEval.total_samples} samples)
            </div>
            {catChartData && (
              <div style={{ height: '220px', background: 'var(--surface-raised)', padding: '10px', borderRadius: 'var(--radius-md)', marginBottom: '12px' }}>
                <Bar data={catChartData} options={{ responsive: true, maintainAspectRatio: false, scales: { y: { min: 0, max: 1 } } }} />
              </div>
            )}
            <table className="tx-table">
              <thead>
                <tr><th>Model</th><th>Accuracy</th><th>Macro Precision</th><th>Macro Recall</th><th>Macro F1</th></tr>
              </thead>
              <tbody>
                {catEval.models?.map(m => (
                  <tr key={m.model_name}>
                    <td style={{ fontWeight: '700' }}>{m.model_name}</td>
                    <td>{(m.accuracy * 100).toFixed(1)}%</td>
                    <td>{(m.precision_macro * 100).toFixed(1)}%</td>
                    <td>{(m.recall_macro * 100).toFixed(1)}%</td>
                    <td>{(m.macro_f1 * 100).toFixed(1)}%</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}

        {ablationEval?.results?.length > 0 && (
          <div style={{ marginTop: '18px' }}>
            <div style={{ fontSize: '13px', fontWeight: '700', marginBottom: '8px' }}>
              2. Feature Ablation Study ({ablationEval.dataset_type})
            </div>
            <table className="tx-table">
              <thead><tr><th>Feature Configuration</th><th>Accuracy</th><th>Macro F1</th></tr></thead>
              <tbody>
                {ablationEval.results.map(r => (
                  <tr key={r.configuration}>
                    <td style={{ fontWeight: '600' }}>{r.configuration}</td>
                    <td>{(r.accuracy * 100).toFixed(1)}%</td>
                    <td>{(r.macro_f1 * 100).toFixed(1)}%</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}

        {fcEval?.models?.length > 0 && (
          <div style={{ marginTop: '18px' }}>
            <div style={{ fontSize: '13px', fontWeight: '700', marginBottom: '8px' }}>
              3. Chronological Forecasting Comparison ({fcEval.dataset_type} · {fcEval.total_months} months)
            </div>
            <table className="tx-table">
              <thead><tr><th>Model</th><th>MAE</th><th>RMSE</th><th>MAPE (%)</th></tr></thead>
              <tbody>
                {fcEval.models.map(m => (
                  <tr key={m.model_name}>
                    <td style={{ fontWeight: '700' }}>{m.model_name}</td>
                    <td>{m.mae}</td>
                    <td>{m.rmse}</td>
                    <td>{m.mape ?? 'N/A'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}

        {anomEval?.models?.length > 0 && (
          <div style={{ marginTop: '18px' }}>
            <div style={{ fontSize: '13px', fontWeight: '700', marginBottom: '8px' }}>
              4. Anomaly Detection Benchmark ({anomEval.dataset_type})
            </div>
            <table className="tx-table">
              <thead><tr><th>Detector</th><th>Precision</th><th>Recall</th><th>F1</th><th>False Positive Rate</th></tr></thead>
              <tbody>
                {anomEval.models.map(m => (
                  <tr key={m.model_name}>
                    <td style={{ fontWeight: '700' }}>{m.model_name}</td>
                    <td>{(m.precision * 100).toFixed(1)}%</td>
                    <td>{(m.recall * 100).toFixed(1)}%</td>
                    <td>{(m.f1_score * 100).toFixed(1)}%</td>
                    <td>{(m.false_positive_rate * 100).toFixed(1)}%</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}

        {clustEval?.k_sweep?.length > 0 && (
          <div style={{ marginTop: '18px' }}>
            <div style={{ fontSize: '13px', fontWeight: '700', marginBottom: '8px' }}>
              5. Behaviour Clustering K-Means Sweep ({clustEval.dataset_type} · Best k={clustEval.best_k}, Silhouette={clustEval.best_silhouette_score})
            </div>
            <table className="tx-table">
              <thead><tr><th>Clusters (k)</th><th>Silhouette Score</th><th>Inertia</th></tr></thead>
              <tbody>
                {clustEval.k_sweep.map(k => (
                  <tr key={k.k}>
                    <td style={{ fontWeight: '700' }}>k = {k.k}</td>
                    <td>{k.silhouette_score}</td>
                    <td>{k.inertia}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>
    </div>
  )
}

export default ResearchEvalPanel
