-- 小学至高中基础知识点。先执行知识点年级和目录迁移。
SET NAMES utf8mb4;
CREATE TEMPORARY TABLE curriculum_seed (
    subject VARCHAR(20) NOT NULL,
    grade VARCHAR(20) NOT NULL,
    chapter VARCHAR(100) NOT NULL,
    name VARCHAR(100) NOT NULL,
    sort_order INT NOT NULL,
    PRIMARY KEY (subject, grade, name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO curriculum_seed (subject, grade, chapter, name, sort_order) VALUES
('Chinese', '一年级', '识字与朗读', '声母与韵母', 1),
('Chinese', '一年级', '识字与朗读', '声调与拼读', 2),
('Chinese', '一年级', '识字与朗读', '基本笔画与笔顺', 3),
('Chinese', '一年级', '识字与朗读', '按标点停顿', 4),
('Chinese', '二年级', '字词与表达', '部首查字法', 1),
('Chinese', '二年级', '字词与表达', '形近字辨析', 2),
('Chinese', '二年级', '字词与表达', '量词搭配', 3),
('Chinese', '二年级', '字词与表达', '按顺序看图写话', 4),
('Chinese', '三年级', '阅读与习作', '理解关键词句', 1),
('Chinese', '三年级', '阅读与习作', '概括段落意思', 2),
('Chinese', '三年级', '阅读与习作', '观察日记', 3),
('Chinese', '三年级', '阅读与习作', '人物对话标点', 4),
('Chinese', '四年级', '篇章与习作', '梳理叙事顺序', 1),
('Chinese', '四年级', '篇章与习作', '体会修辞效果', 2),
('Chinese', '四年级', '篇章与习作', '抓住特点写景', 3),
('Chinese', '四年级', '篇章与习作', '记事文的起因经过结果', 4),
('Chinese', '五年级', '阅读与表达', '梳理说明方法', 1),
('Chinese', '五年级', '阅读与表达', '体会人物描写', 2),
('Chinese', '五年级', '阅读与表达', '缩写故事', 3),
('Chinese', '五年级', '阅读与表达', '分条说明事物特点', 4),
('Chinese', '六年级', '综合阅读与习作', '概括文章中心', 1),
('Chinese', '六年级', '综合阅读与习作', '提取非连续性文本信息', 2),
('Chinese', '六年级', '综合阅读与习作', '围绕中心选材', 3),
('Chinese', '六年级', '综合阅读与习作', '修改习作', 4),
('Chinese', '七年级', '阅读与写作', '记叙文线索', 1),
('Chinese', '七年级', '阅读与写作', '人物描写方法', 2),
('Chinese', '七年级', '阅读与写作', '文言实词语境义', 3),
('Chinese', '七年级', '阅读与写作', '借景抒情', 4),
('Chinese', '八年级', '阅读与写作', '新闻要素', 1),
('Chinese', '八年级', '阅读与写作', '说明顺序', 2),
('Chinese', '八年级', '阅读与写作', '说明语言准确性', 3),
('Chinese', '八年级', '阅读与写作', '古诗意象', 4),
('Chinese', '九年级', '阅读与写作', '论点与论据', 1),
('Chinese', '九年级', '阅读与写作', '论证方法', 2),
('Chinese', '九年级', '阅读与写作', '小说情节与人物', 3),
('Chinese', '九年级', '阅读与写作', '文言句子翻译', 4),
('Chinese', '高一', '文学与实用阅读', '诗歌意象与意境', 1),
('Chinese', '高一', '文学与实用阅读', '散文结构', 2),
('Chinese', '高一', '文学与实用阅读', '叙事视角', 3),
('Chinese', '高一', '文学与实用阅读', '实用文信息筛选', 4),
('Chinese', '高二', '思辨与专题阅读', '论证结构', 1),
('Chinese', '高二', '思辨与专题阅读', '材料之间的观点关系', 2),
('Chinese', '高二', '思辨与专题阅读', '文言特殊句式', 3),
('Chinese', '高二', '思辨与专题阅读', '小说叙事作用', 4),
('Chinese', '高三', '综合阅读与写作', '多文本比较', 1),
('Chinese', '高三', '综合阅读与写作', '古诗情感辨析', 2),
('Chinese', '高三', '综合阅读与写作', '论述类文本推断', 3),
('Chinese', '高三', '综合阅读与写作', '材料作文立意与论证', 4),
('Math', '一年级', '数与运算', '数的组成', 1),
('Math', '一年级', '数与运算', '20以内进位加法', 2),
('Math', '一年级', '数与运算', '20以内退位减法', 3),
('Math', '一年级', '数与运算', '辨认立体图形', 4),
('Math', '二年级', '运算与测量', '表内乘法口诀', 1),
('Math', '二年级', '运算与测量', '平均分与除法', 2),
('Math', '二年级', '运算与测量', '长度单位换算', 3),
('Math', '二年级', '运算与测量', '认识直角', 4),
('Math', '三年级', '运算与图形', '多位数乘一位数', 1),
('Math', '三年级', '运算与图形', '周长计算', 2),
('Math', '三年级', '运算与图形', '长方形面积', 3),
('Math', '三年级', '运算与图形', '分数的初步认识', 4),
('Math', '四年级', '运算与图形', '四则混合运算', 1),
('Math', '四年级', '运算与图形', '乘法分配律', 2),
('Math', '四年级', '运算与图形', '小数的意义', 3),
('Math', '四年级', '运算与图形', '三角形分类', 4),
('Math', '五年级', '数与空间', '小数乘除法', 1),
('Math', '五年级', '数与空间', '因数与倍数', 2),
('Math', '五年级', '数与空间', '分数通分', 3),
('Math', '五年级', '数与空间', '长方体和正方体体积', 4),
('Math', '六年级', '比例与统计', '分数乘除法', 1),
('Math', '六年级', '比例与统计', '百分率应用', 2),
('Math', '六年级', '比例与统计', '正比例与反比例', 3),
('Math', '六年级', '比例与统计', '圆的面积', 4),
('Math', '六年级', '比例与统计', '扇形统计图', 5),
('Math', '七年级', '数与方程', '有理数乘除法', 1),
('Math', '七年级', '数与方程', '整式加减', 2),
('Math', '七年级', '数与方程', '一元一次方程解法', 3),
('Math', '七年级', '数与方程', '平行线的判定', 4),
('Math', '七年级', '数与方程', '二元一次方程组', 5),
('Math', '八年级', '代数与几何', '整式因式分解', 1),
('Math', '八年级', '代数与几何', '分式方程', 2),
('Math', '八年级', '代数与几何', '三角形全等的判定', 3),
('Math', '八年级', '代数与几何', '勾股定理', 4),
('Math', '八年级', '代数与几何', '一次函数图象', 5),
('Math', '九年级', '函数与几何', '一元二次方程的解法', 1),
('Math', '九年级', '函数与几何', '二次函数图象', 2),
('Math', '九年级', '函数与几何', '相似三角形的判定', 3),
('Math', '九年级', '函数与几何', '圆周角定理', 4),
('Math', '九年级', '函数与几何', '锐角三角函数', 5),
('Math', '高一', '函数与代数', '集合的交并补', 1),
('Math', '高一', '函数与代数', '函数定义域', 2),
('Math', '高一', '函数与代数', '函数单调性', 3),
('Math', '高一', '函数与代数', '指数与对数运算', 4),
('Math', '高一', '函数与代数', '三角函数图象', 5),
('Math', '高二', '数列与空间', '等差与等比数列', 1),
('Math', '高二', '数列与空间', '空间向量数量积', 2),
('Math', '高二', '数列与空间', '直线与圆的位置关系', 3),
('Math', '高二', '数列与空间', '椭圆标准方程', 4),
('Math', '高二', '数列与空间', '导数与单调性', 5),
('Math', '高三', '综合与概率', '导数求最值与恒成立', 1),
('Math', '高三', '综合与概率', '圆锥曲线综合', 2),
('Math', '高三', '综合与概率', '排列组合', 3),
('Math', '高三', '综合与概率', '二项分布的期望与方差', 4),
('Math', '高三', '综合与概率', '抽样与统计推断', 5),
('English', '一年级', '听说启蒙', '课堂指令听辨', 1),
('English', '一年级', '听说启蒙', '问候与告别', 2),
('English', '一年级', '听说启蒙', '数字与颜色听辨', 3),
('English', '二年级', '听说启蒙', '介绍家人', 1),
('English', '二年级', '听说启蒙', '描述物品位置', 2),
('English', '二年级', '听说启蒙', '听图配对', 3),
('English', '三年级', '语音与句型', '字母书写', 1),
('English', '三年级', '语音与句型', '字母与音素对应', 2),
('English', '三年级', '语音与句型', '姓名问答', 3),
('English', '三年级', '语音与句型', '单复数初步', 4),
('English', '四年级', '句型与阅读', '介绍日常活动', 1),
('English', '四年级', '句型与阅读', '描述天气', 2),
('English', '四年级', '句型与阅读', '时间读法', 3),
('English', '四年级', '句型与阅读', '根据图文找细节', 4),
('English', '五年级', '句型与阅读', '频率副词', 1),
('English', '五年级', '句型与阅读', '现在进行时', 2),
('English', '五年级', '句型与阅读', '地点介词', 3),
('English', '五年级', '句型与阅读', '按提示写人物介绍', 4),
('English', '六年级', '句型与表达', '一般过去时', 1),
('English', '六年级', '句型与表达', '一般将来时', 2),
('English', '六年级', '句型与表达', '形容词比较级', 3),
('English', '六年级', '句型与表达', '短文主旨提取', 4),
('English', '七年级', '基础语法与阅读', '一般现在时第三人称单数', 1),
('English', '七年级', '基础语法与阅读', '可数与不可数名词', 2),
('English', '七年级', '基础语法与阅读', 'There be句型', 3),
('English', '七年级', '基础语法与阅读', '阅读细节定位', 4),
('English', '八年级', '语法与语篇', '形容词比较级与最高级', 1),
('English', '八年级', '语法与语篇', '过去进行时', 2),
('English', '八年级', '语法与语篇', '不定式作宾语', 3),
('English', '八年级', '语法与语篇', '语篇衔接词', 4),
('English', '九年级', '语法与综合表达', '现在完成时', 1),
('English', '九年级', '语法与综合表达', '被动语态', 2),
('English', '九年级', '语法与综合表达', '宾语从句语序', 3),
('English', '九年级', '语法与综合表达', '定语从句关系词', 4),
('English', '高一', '句法与阅读', '句子成分', 1),
('English', '高一', '句法与阅读', '非谓语动词基本形式', 2),
('English', '高一', '句法与阅读', '限制性定语从句', 3),
('English', '高一', '句法与阅读', '上下文猜词', 4),
('English', '高二', '句法与语篇', '名词性从句', 1),
('English', '高二', '句法与语篇', '非谓语动词作状语', 2),
('English', '高二', '句法与语篇', '虚拟语气', 3),
('English', '高二', '句法与语篇', '作者态度推断', 4),
('English', '高三', '阅读与写作', '长难句主干分析', 1),
('English', '高三', '阅读与写作', '语篇逻辑与七选五', 2),
('English', '高三', '阅读与写作', '应用文得体表达', 3),
('English', '高三', '阅读与写作', '读后续写情节衔接', 4),
('Physics', '八年级', '力热声光', '速度与运动图象', 1),
('Physics', '八年级', '力热声光', '声音的产生与传播', 2),
('Physics', '八年级', '力热声光', '光的反射与折射', 3),
('Physics', '八年级', '力热声光', '质量与密度', 4),
('Physics', '八年级', '力热声光', '压强与浮力', 5),
('Physics', '九年级', '电学与能量', '热量与比热容', 1),
('Physics', '九年级', '电学与能量', '串并联电路', 2),
('Physics', '九年级', '电学与能量', '电学欧姆定律', 3),
('Physics', '九年级', '电学与能量', '电功与电功率', 4),
('Physics', '九年级', '电学与能量', '电磁感应', 5),
('Physics', '高一', '力学', '匀变速直线运动', 1),
('Physics', '高一', '力学', '受力分析', 2),
('Physics', '高一', '力学', '牛顿第二定律', 3),
('Physics', '高一', '力学', '平抛运动', 4),
('Physics', '高一', '力学', '机械能守恒', 5),
('Physics', '高二', '电磁学与振动', '电场强度与电势', 1),
('Physics', '高二', '电磁学与振动', '闭合电路欧姆定律', 2),
('Physics', '高二', '电磁学与振动', '洛伦兹力', 3),
('Physics', '高二', '电磁学与振动', '法拉第电磁感应定律', 4),
('Physics', '高二', '电磁学与振动', '简谐运动', 5),
('Physics', '高三', '物理综合', '动量守恒与碰撞', 1),
('Physics', '高三', '物理综合', '热力学第一定律', 2),
('Physics', '高三', '物理综合', '光电效应', 3),
('Physics', '高三', '物理综合', '带电粒子在复合场中的运动', 4),
('Physics', '高三', '物理综合', '实验数据与误差', 5),
('Chemistry', '九年级', '化学基础', '物质分类', 1),
('Chemistry', '九年级', '化学基础', '原子结构', 2),
('Chemistry', '九年级', '化学基础', '化学式与化合价', 3),
('Chemistry', '九年级', '化学基础', '质量守恒与方程式配平', 4),
('Chemistry', '九年级', '化学基础', '酸碱盐反应', 5),
('Chemistry', '高一', '物质与反应', '物质的量', 1),
('Chemistry', '高一', '物质与反应', '离子方程式', 2),
('Chemistry', '高一', '物质与反应', '氧化还原反应', 3),
('Chemistry', '高一', '物质与反应', '元素周期律', 4),
('Chemistry', '高一', '物质与反应', '化学键', 5),
('Chemistry', '高二', '反应原理与有机', '化学反应速率', 1),
('Chemistry', '高二', '反应原理与有机', '化学平衡移动', 2),
('Chemistry', '高二', '反应原理与有机', '弱电解质电离', 3),
('Chemistry', '高二', '反应原理与有机', '原电池与电解池', 4),
('Chemistry', '高二', '反应原理与有机', '有机官能团', 5),
('Chemistry', '高三', '化学综合', '平衡常数与转化率', 1),
('Chemistry', '高三', '化学综合', '滴定终点与误差', 2),
('Chemistry', '高三', '化学综合', '结构与性质关系', 3),
('Chemistry', '高三', '化学综合', '有机合成路线', 4),
('Chemistry', '高三', '化学综合', '化工流程分析', 5),
('Biology', '七年级', '细胞与生物体', '显微镜使用', 1),
('Biology', '七年级', '细胞与生物体', '动植物细胞结构', 2),
('Biology', '七年级', '细胞与生物体', '细胞分裂与分化', 3),
('Biology', '七年级', '细胞与生物体', '光合作用与呼吸作用', 4),
('Biology', '八年级', '生命活动与遗传', '生物的生殖与发育', 1),
('Biology', '八年级', '生命活动与遗传', '性状与遗传', 2),
('Biology', '八年级', '生命活动与遗传', '基因与染色体', 3),
('Biology', '八年级', '生命活动与遗传', '生物分类', 4),
('Biology', '八年级', '生命活动与遗传', '传染病与免疫', 5),
('Biology', '高一', '细胞与遗传', '细胞膜物质运输', 1),
('Biology', '高一', '细胞与遗传', '酶与ATP', 2),
('Biology', '高一', '细胞与遗传', '有丝分裂与减数分裂', 3),
('Biology', '高一', '细胞与遗传', '孟德尔遗传规律', 4),
('Biology', '高一', '细胞与遗传', 'DNA复制与基因表达', 5),
('Biology', '高二', '调节与生态', '神经与体液调节', 1),
('Biology', '高二', '调节与生态', '免疫调节', 2),
('Biology', '高二', '调节与生态', '植物激素', 3),
('Biology', '高二', '调节与生态', '种群数量变化', 4),
('Biology', '高二', '调节与生态', '生态系统能量流动', 5),
('Biology', '高三', '实验与专题', '育种方法比较', 1),
('Biology', '高三', '实验与专题', '基因工程基本工具', 2),
('Biology', '高三', '实验与专题', '对照实验设计', 3),
('Biology', '高三', '实验与专题', '遗传系谱推断', 4),
('Biology', '高三', '实验与专题', '生态调查取样', 5),
('History', '七年级', '中国古代史', '早期国家形成', 1),
('History', '七年级', '中国古代史', '秦汉统一', 2),
('History', '七年级', '中国古代史', '多民族政权并立', 3),
('History', '七年级', '中国古代史', '隋唐制度与文化', 4),
('History', '七年级', '中国古代史', '明清国家治理', 5),
('History', '八年级', '中国近现代史', '鸦片战争与条约', 1),
('History', '八年级', '中国近现代史', '近代救亡探索', 2),
('History', '八年级', '中国近现代史', '全民族抗战', 3),
('History', '八年级', '中国近现代史', '新中国成立', 4),
('History', '八年级', '中国近现代史', '改革开放', 5),
('History', '九年级', '世界史', '古代文明', 1),
('History', '九年级', '世界史', '文艺复兴与新航路', 2),
('History', '九年级', '世界史', '工业革命', 3),
('History', '九年级', '世界史', '两次世界大战', 4),
('History', '九年级', '世界史', '战后国际格局', 5),
('History', '高一', '中外历史纲要', '中国古代制度演变', 1),
('History', '高一', '中外历史纲要', '近代中国转型', 2),
('History', '高一', '中外历史纲要', '世界市场形成', 3),
('History', '高一', '中外历史纲要', '资本主义制度发展', 4),
('History', '高一', '中外历史纲要', '现代世界格局', 5),
('History', '高二', '专题史', '国家制度与社会治理', 1),
('History', '高二', '专题史', '人口迁徙', 2),
('History', '高二', '专题史', '经济与社会生活', 3),
('History', '高二', '专题史', '文化交流与传播', 4),
('History', '高二', '专题史', '近代国际秩序', 5),
('History', '高三', '史料与解释', '史料来源与可信度', 1),
('History', '高三', '史料与解释', '历史时空定位', 2),
('History', '高三', '史料与解释', '历史因果分析', 3),
('History', '高三', '史料与解释', '同类事件比较', 4),
('History', '高三', '史料与解释', '史论结合', 5),
('Geography', '七年级', '地球与自然环境', '经纬网定位', 1),
('Geography', '七年级', '地球与自然环境', '等高线判读', 2),
('Geography', '七年级', '地球与自然环境', '天气与气候', 3),
('Geography', '七年级', '地球与自然环境', '世界人口分布', 4),
('Geography', '七年级', '地球与自然环境', '地域文化差异', 5),
('Geography', '八年级', '中国地理', '中国地形与气候', 1),
('Geography', '八年级', '中国地理', '主要河流', 2),
('Geography', '八年级', '中国地理', '四大地理区域', 3),
('Geography', '八年级', '中国地理', '交通网络与产业分布', 4),
('Geography', '高一', '自然与人文地理', '大气受热过程', 1),
('Geography', '高一', '自然与人文地理', '热力环流', 2),
('Geography', '高一', '自然与人文地理', '水循环', 3),
('Geography', '高一', '自然与人文地理', '人口迁移', 4),
('Geography', '高一', '自然与人文地理', '城镇空间结构', 5),
('Geography', '高一', '自然与人文地理', '产业区位', 6),
('Geography', '高二', '区域与环境', '地球运动与昼夜长短', 1),
('Geography', '高二', '区域与环境', '洋流及其影响', 2),
('Geography', '高二', '区域与环境', '自然地理环境整体性', 3),
('Geography', '高二', '区域与环境', '区域产业转型', 4),
('Geography', '高二', '区域与环境', '资源跨区域调配', 5),
('Geography', '高三', '区域综合', '地理统计图判读', 1),
('Geography', '高三', '区域综合', '流域综合治理', 2),
('Geography', '高三', '区域综合', '区域差异比较', 3),
('Geography', '高三', '区域综合', '资源环境承载力', 4),
('Geography', '高三', '区域综合', '自然灾害成因与防治', 5),
('Politics', '七年级', '成长与交往', '认识自我', 1),
('Politics', '七年级', '成长与交往', '友谊与交往', 2),
('Politics', '七年级', '成长与交往', '情绪管理', 3),
('Politics', '七年级', '成长与交往', '集体生活', 4),
('Politics', '七年级', '成长与交往', '法律保护未成年人', 5),
('Politics', '八年级', '法治与社会', '社会规则与责任', 1),
('Politics', '八年级', '法治与社会', '维护国家利益', 2),
('Politics', '八年级', '法治与社会', '宪法地位', 3),
('Politics', '八年级', '法治与社会', '公民权利和义务', 4),
('Politics', '八年级', '法治与社会', '国家机构', 5),
('Politics', '九年级', '国家与发展', '改革与创新', 1),
('Politics', '九年级', '国家与发展', '民主参与', 2),
('Politics', '九年级', '国家与发展', '法治政府', 3),
('Politics', '九年级', '国家与发展', '中华文化与民族精神', 4),
('Politics', '九年级', '国家与发展', '绿色发展', 5),
('Politics', '高一', '政治与经济基础', '中国特色社会主义道路', 1),
('Politics', '高一', '政治与经济基础', '我国基本经济制度', 2),
('Politics', '高一', '政治与经济基础', '市场调节与宏观调控', 3),
('Politics', '高一', '政治与经济基础', '收入分配与社会保障', 4),
('Politics', '高二', '政治法治与哲学', '人民代表大会制度', 1),
('Politics', '高二', '政治法治与哲学', '全面依法治国', 2),
('Politics', '高二', '政治法治与哲学', '物质与意识', 3),
('Politics', '高二', '政治法治与哲学', '矛盾分析法', 4),
('Politics', '高二', '政治法治与哲学', '社会存在与社会意识', 5),
('Politics', '高三', '专题与应用', '经济全球化', 1),
('Politics', '高三', '专题与应用', '民事权利与责任', 2),
('Politics', '高三', '专题与应用', '合同成立与履行', 3),
('Politics', '高三', '专题与应用', '复合判断推理', 4),
('Politics', '高三', '专题与应用', '辩证思维方法', 5);

START TRANSACTION;
INSERT IGNORE INTO t_knowledge_directory_scope (subject)
SELECT DISTINCT LOWER(subject) FROM curriculum_seed ORDER BY 1;

-- 与管理页编辑目录使用相同的锁，避免导入时并发生成目录。
SELECT scope.subject FROM t_knowledge_directory_scope scope
JOIN (SELECT DISTINCT LOWER(subject) AS subject FROM curriculum_seed) seed
  ON seed.subject = scope.subject
ORDER BY scope.subject FOR UPDATE OF scope;

INSERT INTO t_knowledge_directory (subject, parent_id, name, grade, sort_order)
SELECT DISTINCT LOWER(s.subject), 0, s.grade, s.grade,
       FIELD(s.grade, '一年级','二年级','三年级','四年级','五年级','六年级',
                      '七年级','八年级','九年级','高一','高二','高三')
FROM curriculum_seed s
WHERE NOT EXISTS (
    SELECT 1 FROM t_knowledge_directory d
    WHERE d.subject = s.subject AND d.parent_id = 0 AND d.grade = s.grade
      AND d.name = s.grade AND d.knowledge_id IS NULL
);

CREATE TEMPORARY TABLE curriculum_chapters ENGINE=InnoDB AS
SELECT s.subject, s.grade, s.chapter, MIN(d.id) AS grade_id
FROM curriculum_seed s
JOIN t_knowledge_directory d ON d.subject = s.subject AND d.parent_id = 0
    AND d.grade = s.grade AND d.name = s.grade AND d.knowledge_id IS NULL
GROUP BY s.subject, s.grade, s.chapter;

INSERT INTO t_knowledge_directory (subject, parent_id, name, grade, sort_order)
SELECT LOWER(c.subject), c.grade_id, c.chapter, c.grade, 100
FROM curriculum_chapters c
WHERE NOT EXISTS (
    SELECT 1 FROM t_knowledge_directory d
    WHERE d.subject = c.subject AND d.parent_id = c.grade_id AND d.name = c.chapter
      AND d.knowledge_id IS NULL
);

-- 复用共享的同名、同年级或未标年级知识点，优先复用已经归类的记录。
CREATE TEMPORARY TABLE curriculum_matches ENGINE=InnoDB AS
SELECT s.*, (
    SELECT p.id FROM t_knowledge_point p
    LEFT JOIN t_knowledge_directory d ON d.knowledge_id = p.id
    WHERE p.subject = s.subject AND p.name = s.name AND p.deleted = 0 AND p.tenant_id IS NULL
      AND (p.grade = s.grade OR p.grade IS NULL OR p.grade = '')
    ORDER BY (d.id IS NOT NULL) DESC, (p.grade <=> s.grade) DESC, p.id
    LIMIT 1
) AS point_id
FROM curriculum_seed s;

INSERT INTO t_knowledge_point (subject, grade, name, parent_id, level, sort_order, status, deleted)
SELECT subject, grade, name, 0, 4, sort_order, 1, 0
FROM curriculum_matches WHERE point_id IS NULL;

UPDATE curriculum_matches m
SET point_id = (
    SELECT MIN(p.id) FROM t_knowledge_point p
    WHERE p.subject = m.subject AND p.grade = m.grade AND p.name = m.name
      AND p.tenant_id IS NULL AND p.deleted = 0
)
WHERE m.point_id IS NULL;

INSERT INTO t_knowledge_directory (subject, parent_id, name, grade, sort_order, knowledge_id)
SELECT LOWER(m.subject), MIN(chapter.id), m.name, m.grade, m.sort_order, m.point_id
FROM curriculum_matches m
JOIN curriculum_chapters c ON c.subject = m.subject AND c.grade = m.grade AND c.chapter = m.chapter
JOIN t_knowledge_directory chapter ON chapter.subject = m.subject AND chapter.parent_id = c.grade_id
    AND chapter.name = m.chapter AND chapter.knowledge_id IS NULL
LEFT JOIN t_knowledge_directory assigned ON assigned.knowledge_id = m.point_id
WHERE assigned.id IS NULL
GROUP BY m.subject, m.grade, m.name, m.sort_order, m.point_id;

COMMIT;
DROP TEMPORARY TABLE curriculum_matches, curriculum_chapters, curriculum_seed;
