import React, { useState } from 'react'
import { Upload, X, CheckCircle2, AlertTriangle, FileText } from 'lucide-react'
import api from '../api/axios'
import { useAuth } from '../context/AuthContext'

const STANDARD_CATEGORIES = [
  'Food & Dining',
  'Utilities & Bills',
  'Shopping & Tech',
  'Transportation',
  'Entertainment',
  'Subscriptions',
  'Healthcare',
  'Insurance',
  'Investments',
  'Income & Salary',
  'Freelance & Business',
  'Uncategorized',
]

function DocumentImportModal({ isOpen, onClose, onImported }) {
  const { user } = useAuth()
  const currency = user?.preferredCurrency || 'USD'

  const [file, setFile] = useState(null)
  const [preview, setPreview] = useState(null)
  const [candidates, setCandidates] = useState([])
  const [loading, setLoading] = useState(false)
  const [saving, setSaving] = useState(false)
  const [errorMsg, setErrorMsg] = useState('')
  const [resultMsg, setResultMsg] = useState('')

  if (!isOpen) return null

  const handleUploadPreview = async (e) => {
    e.preventDefault()
    if (!file) {
      setErrorMsg('Please select a CSV, PDF, or receipt image file.')
      return
    }
    setLoading(true)
    setErrorMsg('')
    setResultMsg('')
    try {
      const formData = new FormData()
      formData.append('file', file)
      formData.append('currency', currency)
      const res = await api.post('/import/preview', formData, {
        headers: { 'Content-Type': 'multipart/form-data' },
      })
      setPreview(res.data)
      setCandidates(res.data.candidates || [])
    } catch (err) {
      setErrorMsg(err.response?.data?.message || 'Failed to parse uploaded document.')
    } finally {
      setLoading(false)
    }
  }

  const updateRow = (idx, field, value) => {
    setCandidates(prev => prev.map((r, i) => (i === idx ? { ...r, [field]: value } : r)))
  }

  const handleConfirmImport = async () => {
    setSaving(true)
    setErrorMsg('')
    try {
      const res = await api.post('/import/confirm', { currency, items: candidates })
      const { saved_expenses, saved_incomes, skipped_duplicates } = res.data
      setResultMsg(`Imported ${saved_expenses} expense(s) and ${saved_incomes} income(s). Skipped ${skipped_duplicates} duplicate(s).`)
      if (onImported) onImported()
    } catch (err) {
      setErrorMsg(err.response?.data?.message || 'Failed to save confirmed transactions.')
    } finally {
      setSaving(false)
    }
  }

  return (
    <div className="modal-overlay" onClick={onClose} role="dialog" aria-modal="true">
      <div className="modal-card" onClick={e => e.stopPropagation()} style={{ maxWidth: '860px', width: '95%' }}>
        <div className="modal-header">
          <div>
            <h2 className="modal-title">
              <FileText size={18} style={{ color: 'var(--accent-light)' }} />
              Receipt OCR &amp; Bank Statement Import (Preview Required)
            </h2>
            <p style={{ fontSize: '12px', color: 'var(--text-muted)', margin: '2px 0 0' }}>
              Supports CSV, PDF statements, and receipt images. Nothing is saved until you verify and confirm.
            </p>
          </div>
          <button className="btn-close" onClick={onClose} aria-label="Close">
            <X size={18} />
          </button>
        </div>

        {errorMsg && (
          <div className="alert alert-error" style={{ marginBottom: '12px' }}>
            <AlertTriangle size={15} /> {errorMsg}
          </div>
        )}
        {resultMsg && (
          <div className="alert" style={{ marginBottom: '12px', background: 'var(--color-positive-subtle)', border: '1px solid var(--color-positive-border)', color: 'var(--color-positive)' }}>
            <CheckCircle2 size={15} /> {resultMsg}
          </div>
        )}

        <form onSubmit={handleUploadPreview} style={{ display: 'flex', gap: '10px', alignItems: 'center', marginBottom: '16px', flexWrap: 'wrap' }}>
          <input
            type="file"
            accept=".csv,.pdf,.png,.jpg,.jpeg,.webp"
            onChange={e => setFile(e.target.files?.[0] || null)}
            className="input-field"
            style={{ flex: 1 }}
          />
          <button type="submit" className="btn-primary" disabled={loading}>
            <Upload size={14} /> {loading ? 'Extracting...' : 'Extract & Preview'}
          </button>
        </form>

        {preview?.warnings?.length > 0 && (
          <div className="alert" style={{ marginBottom: '12px', background: 'var(--color-warning-subtle)', border: '1px solid var(--color-warning-border)', color: 'var(--color-warning)', fontSize: '12px' }}>
            <AlertTriangle size={14} /> {preview.warnings.join(' ')}
          </div>
        )}

        {candidates.length > 0 && (
          <>
            <div style={{ maxHeight: '340px', overflowY: 'auto', marginBottom: '16px' }}>
              <table className="tx-table">
                <thead>
                  <tr>
                    <th>Save</th>
                    <th>Date</th>
                    <th>Description / Merchant</th>
                    <th>Type</th>
                    <th>Category</th>
                    <th>Amount ({currency})</th>
                    <th>Status</th>
                  </tr>
                </thead>
                <tbody>
                  {candidates.map((row, idx) => (
                    <tr key={idx}>
                      <td>
                        <input
                          type="checkbox"
                          checked={Boolean(row.selected)}
                          onChange={e => updateRow(idx, 'selected', e.target.checked)}
                        />
                      </td>
                      <td>
                        <input
                          type="date"
                          value={row.date || ''}
                          onChange={e => updateRow(idx, 'date', e.target.value)}
                          className="input-field"
                          style={{ height: '30px', fontSize: '12px', width: '130px' }}
                        />
                      </td>
                      <td>
                        <input
                          type="text"
                          value={row.description || ''}
                          onChange={e => updateRow(idx, 'description', e.target.value)}
                          className="input-field"
                          style={{ height: '30px', fontSize: '12px', minWidth: '160px' }}
                        />
                      </td>
                      <td>
                        <select
                          value={row.type || 'EXPENSE'}
                          onChange={e => updateRow(idx, 'type', e.target.value)}
                          className="input-field"
                          style={{ height: '30px', fontSize: '12px' }}
                        >
                          <option value="EXPENSE">EXPENSE</option>
                          <option value="INCOME">INCOME</option>
                        </select>
                      </td>
                      <td>
                        <select
                          value={row.category || 'Uncategorized'}
                          onChange={e => updateRow(idx, 'category', e.target.value)}
                          className="input-field"
                          style={{ height: '30px', fontSize: '12px' }}
                        >
                          {STANDARD_CATEGORIES.map(c => <option key={c} value={c}>{c}</option>)}
                        </select>
                      </td>
                      <td>
                        <input
                          type="number"
                          step="0.01"
                          value={row.amount ?? ''}
                          onChange={e => updateRow(idx, 'amount', e.target.value)}
                          className="input-field"
                          style={{ height: '30px', fontSize: '12px', width: '95px' }}
                        />
                      </td>
                      <td style={{ fontSize: '11px' }}>
                        {row.isDuplicate ? (
                          <span className="chip chip-warn">Duplicate</span>
                        ) : (
                          <span className="chip chip-info">{row.confidenceSource || 'PREVIEW'}</span>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>

            <div className="modal-actions">
              <button type="button" className="btn-secondary" onClick={onClose}>Close</button>
              <button type="button" className="btn-primary" onClick={handleConfirmImport} disabled={saving}>
                {saving ? 'Saving Verified Rows...' : 'Confirm & Save Selected'}
              </button>
            </div>
          </>
        )}
      </div>
    </div>
  )
}

export default DocumentImportModal
