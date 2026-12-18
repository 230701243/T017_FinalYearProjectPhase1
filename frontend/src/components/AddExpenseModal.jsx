import { useState, useEffect } from 'react'
import { ArrowDownRight, X, AlertTriangle, AlertCircle } from 'lucide-react'
import { useTranslation } from 'react-i18next'
import api from '../api/axios'
import { useAuth } from '../context/AuthContext'
import { toUsd, getCurrencySymbol } from '../utils/currency'

function AddExpenseModal({ isOpen, onClose, onExpenseAdded }) {
  const { t } = useTranslation()
  const { user } = useAuth()
  const currencySymbol = getCurrencySymbol(user?.preferredCurrency)
  const currencyCode = user?.preferredCurrency || 'USD'

  const [amount,        setAmount]        = useState('')
  const [description,   setDescription]   = useState('')
  const [merchantName,  setMerchantName]  = useState('')
  const [category,      setCategory]      = useState('AUTO')
  const [paymentMethod, setPaymentMethod] = useState('UPI')
  const [error,         setError]         = useState('')
  const [fieldErrors,   setFieldErrors]   = useState({})
  const [loading,       setLoading]       = useState(false)

  useEffect(() => {
    const handleKeyDown = (e) => {
      if (e.key === 'Escape' && isOpen) onClose()
    }
    window.addEventListener('keydown', handleKeyDown)
    return () => window.removeEventListener('keydown', handleKeyDown)
  }, [isOpen, onClose])

  if (!isOpen) return null

  const validate = () => {
    const errors = {}
    const numAmount = parseFloat(amount)
    if (!amount || isNaN(numAmount) || numAmount <= 0) {
      errors.amount = t('modals.enterValidAmount')
    }
    if (!description.trim()) {
      errors.description = t('modals.descriptionRequired')
    }
    setFieldErrors(errors)
    return Object.keys(errors).length === 0
  }

  const handleSubmit = async (e) => {
    e.preventDefault()
    setError('')

    if (!validate()) return

    setLoading(true)
    try {
      // Convert entered amount to standard USD for backend persistence
      const numAmount = parseFloat(amount)
      const usdAmount = toUsd(numAmount, currencyCode)
      const payload = {
        amount: usdAmount,
        description: description.trim(),
        paymentMethod,
        merchantName: merchantName.trim() || null,
        category: category === 'AUTO' ? null : category,
      }
      const res = await api.post('/expenses', payload)

      // Reset form & notify parent
      setAmount('')
      setDescription('')
      setMerchantName('')
      setCategory('AUTO')
      setPaymentMethod('UPI')
      setFieldErrors({})
      onExpenseAdded(res.data)
      onClose()
    } catch (err) {
      setError(err.response?.data?.message || t('common.error'))
    } finally {
      setLoading(false)
    }
  }

  return (
    <div className="modal-overlay" onClick={onClose} role="dialog" aria-modal="true" aria-labelledby="modal-title">
      <div className="modal-card" onClick={e => e.stopPropagation()}>
        <div className="modal-header">
          <h2 id="modal-title" className="modal-title">
            <ArrowDownRight size={18} strokeWidth={2} style={{ color: 'var(--color-negative)' }} />
            {t('modals.addExpenseTitle')}
          </h2>
          <button className="btn-close" onClick={onClose} aria-label={t('common.close')}>
            <X size={18} />
          </button>
        </div>

        {error && (
          <div className="alert alert-error" role="alert" style={{ marginBottom: '16px' }}>
            <AlertTriangle size={15} />
            {error}
          </div>
        )}

        <form onSubmit={handleSubmit} className="auth-form" noValidate>
          {/* Field 1: Amount */}
          <div className="form-group">
            <label className="field-label" htmlFor="expense-amount">
              <span>{t('modals.amountLabel', { symbol: currencySymbol, code: currencyCode })}</span>
              <span style={{ fontSize: '11px', color: 'var(--text-muted)', fontWeight: 400 }}>{t('modals.convertsToUsd')}</span>
            </label>
            <input
              id="expense-amount"
              type="number"
              step="0.01"
              min="0.01"
              value={amount}
              onChange={(e) => {
                setAmount(e.target.value)
                if (fieldErrors.amount) setFieldErrors(prev => ({ ...prev, amount: null }))
              }}
              placeholder={`e.g. ${currencyCode === 'INR' ? '2500.00' : '250.00'}`}
              className={fieldErrors.amount ? 'input-has-error' : ''}
              required
              autoFocus
            />
            {fieldErrors.amount && (
              <div className="field-error">
                <AlertCircle size={13} />
                <span>{fieldErrors.amount}</span>
              </div>
            )}
          </div>

          {/* Field 2: Description */}
          <div className="form-group">
            <label className="field-label" htmlFor="expense-desc">{t('modals.descriptionLabel')}</label>
            <input
              id="expense-desc"
              type="text"
              value={description}
              onChange={(e) => {
                setDescription(e.target.value)
                if (fieldErrors.description) setFieldErrors(prev => ({ ...prev, description: null }))
              }}
              placeholder="e.g. Grocery shopping"
              className={fieldErrors.description ? 'input-has-error' : ''}
              required
            />
            {fieldErrors.description && (
              <div className="field-error">
                <AlertCircle size={13} />
                <span>{fieldErrors.description}</span>
              </div>
            )}
          </div>

          {/* Field 3: Merchant (optional) & Category (AI Auto or Manual) */}
          <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '12px' }}>
            <div className="form-group">
              <label className="field-label" htmlFor="expense-merchant">Merchant (optional)</label>
              <input
                id="expense-merchant"
                type="text"
                value={merchantName}
                onChange={(e) => setMerchantName(e.target.value)}
                placeholder="e.g. Swiggy, Amazon"
              />
            </div>

            <div className="form-group">
              <label className="field-label" htmlFor="expense-category">Category</label>
              <select
                id="expense-category"
                value={category}
                onChange={(e) => setCategory(e.target.value)}
                className="form-select"
              >
                <option value="AUTO">Auto (AI Pipeline)</option>
                <option value="Food & Dining">Food &amp; Dining</option>
                <option value="Utilities & Bills">Utilities &amp; Bills</option>
                <option value="Shopping & Tech">Shopping &amp; Tech</option>
                <option value="Transportation">Transportation</option>
                <option value="Entertainment">Entertainment</option>
                <option value="Subscriptions">Subscriptions</option>
                <option value="Healthcare">Healthcare</option>
                <option value="Insurance">Insurance</option>
                <option value="Investments">Investments</option>
              </select>
            </div>
          </div>

          {/* Field 4: Payment Method */}
          <div className="form-group">
            <label className="field-label" htmlFor="expense-payment">{t('modals.paymentMethod')}</label>
            <select
              id="expense-payment"
              value={paymentMethod}
              onChange={(e) => setPaymentMethod(e.target.value)}
              required
              className="form-select"
            >
              <option value="UPI">UPI</option>
              <option value="Cash">Cash</option>
              <option value="Credit">Credit Card</option>
            </select>
          </div>

          <div className="modal-actions">
            <button
              type="button"
              className="btn-secondary"
              onClick={onClose}
              disabled={loading}
            >
              {t('common.cancel')}
            </button>
            <button
              id="submit-expense-btn"
              type="submit"
              className="btn-primary"
              disabled={loading}
            >
              {loading ? <span className="spinner" /> : t('common.save')}
            </button>
          </div>
        </form>
      </div>
    </div>
  )
}

export default AddExpenseModal

