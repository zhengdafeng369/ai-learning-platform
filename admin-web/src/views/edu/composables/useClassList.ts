import { reactive, ref } from 'vue'
import * as echarts from 'echarts'
import { classPage } from '@/api/student'

/** 班级课程的列表取数：搜索条件、分页与班级人数统计图。 */
export function useClassList() {
  const loading = ref(false)
  const classList = ref<any[]>([])
  const total = ref(0)
  const pageNum = ref(1)
  const pageSize = ref(10)

  const searchForm = reactive({ className: '', gradeCode: '', status: null as number | null })

  const barRef = ref<HTMLElement | null>(null)

  const initBarChart = () => {
    if (!barRef.value || classList.value.length === 0) return
    const chart = echarts.init(barRef.value)
    chart.setOption({
      tooltip: { trigger: 'axis' },
      xAxis: { type: 'category', data: classList.value.map((c: any) => c.className) },
      yAxis: { type: 'value', name: '人数' },
      series: [
        { name: '当前', type: 'bar', data: classList.value.map((c: any) => Number(c.currentStudentCount) || 0), itemStyle: { color: '#409eff' }, barMaxWidth: 40 },
        { name: '上限', type: 'bar', data: classList.value.map((c: any) => Number(c.maxStudentCount) || 0), itemStyle: { color: '#e6a23c' }, barMaxWidth: 40 }
      ]
    })
  }

  const fetchList = async () => {
    loading.value = true
    try {
      const res = await classPage({ pageNum: pageNum.value, pageSize: pageSize.value, className: searchForm.className || undefined, gradeCode: searchForm.gradeCode || undefined, status: searchForm.status })
      classList.value = res.data?.records || []
      total.value = Number(res.data?.total) || 0
      setTimeout(initBarChart, 100)
    } finally { loading.value = false }
  }

  const handleSearch = () => { pageNum.value = 1; fetchList() }
  const handleReset = () => { Object.assign(searchForm, { className: '', gradeCode: '', status: null }); handleSearch() }

  return { loading, classList, total, pageNum, pageSize, searchForm, barRef, fetchList, handleSearch, handleReset }
}
