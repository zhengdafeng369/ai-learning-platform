-- One-time rollout only. Preserve the effective provider of the previous release.
UPDATE t_ai_runtime_settings
SET paper_provider='baidu', handwriting_provider='baidu', figure_mode='baidu', revision=revision+1
WHERE id=1 AND paper_provider <> 'baidu';
